/*
 * ArcSkin Native — Cosmetic texture redirection, live GL hot-swap, and
 * native SettingsLayerV2 Visual-tab switch injection for Arcaea.
 *
 * Uses ONLY data-pointer redirection (GOT slots + .data.rel.ro vtable slot):
 *   - Zero executable .text patching, zero PROT_EXEC pages, zero hardcoded offsets.
 *   - Pure cosmetic texture replacement & live GL hot-swap.
 */

#include <jni.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/asset_manager.h>
#include <android/log.h>
#include <elf.h>
#include <link.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

#define LOG_TAG "ArcSkinNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static_assert(sizeof(std::string) == 24, "Expected 64-bit libc++ std::string");
static_assert(sizeof(std::vector<std::string>) == 24, "Expected 64-bit libc++ std::vector");

namespace {

// ------------------------------------------------------------------ JNI cache

JavaVM *g_jvm = nullptr;
jclass g_bridge_cls = nullptr;
jmethodID g_decode_mid = nullptr;
jmethodID g_on_theme_changed_mid = nullptr;

// ------------------------------------------------------------------ Config state

std::mutex g_cfg_mu;
std::string g_pack_root;
std::string g_custom_root;
std::string g_themes_root;

struct ThemePreset {
    std::string id;
    std::string name;
    std::string notes_src;
    std::string track_src;
    std::string effects_src;
    std::string bg_src;
    bool dynamic_bg = false;
};

std::string g_active_theme_id = "minimal";
std::string g_notes_src = "minimal";
std::string g_track_src = "minimal";
std::string g_effects_src = "minimal";
std::string g_bg_src = "minimal";
std::vector<ThemePreset> g_user_presets;
std::vector<ThemePreset> g_menu_presets;  // Index 0 in menu is Disabled; index 1+ maps to g_menu_presets[idx-1]

std::atomic<bool> g_enabled{true};
std::atomic<bool> g_dynamic_bg{true};
std::atomic<bool> g_use_dynamic_bg_now{true};
std::atomic<bool> g_debug{false};
std::atomic<int64_t> g_sync_rev{0};

std::atomic<bool> g_hooked{false};
std::atomic<bool> g_settings_hooked{false};
std::atomic<bool> g_watcher_started{false};
std::atomic<bool> g_reload_pending{false};
std::atomic<long long> g_replaced_count{0};
std::atomic<long long> g_hotswap_count{0};

void refresh_dynamic_bg_flag_locked() {
    const bool active = g_enabled.load(std::memory_order_relaxed) &&
                        g_dynamic_bg.load(std::memory_order_relaxed) &&
                        (g_bg_src == "minimal");
    g_use_dynamic_bg_now.store(active, std::memory_order_release);
}

// ------------------------------------------------------------------ FakeAsset store

struct FakeAsset {
    std::vector<uint8_t> data;
    size_t pos = 0;
};

std::mutex g_fake_mu;
std::unordered_set<const void *> g_fakes;
std::atomic<int> g_active_fakes{0};

bool is_fake_locked(const AAsset *asset) {
    return asset != nullptr && g_fakes.find(asset) != g_fakes.end();
}

// ------------------------------------------------------------------ Live GL texture tracking

struct TrackedTexture {
    std::string rel;
    AAssetManager *mgr = nullptr;
    GLsizei width = 0;
    GLsizei height = 0;
    bool is_bg_anim = false;
    bool anim_allocated = false;
    GLsizei anim_w = 0;
    GLsizei anim_h = 0;
    int64_t last_anim_ns = 0;
};

std::mutex g_tex_mu;
std::unordered_map<GLuint, TrackedTexture> g_tracked_textures;

// Lock-free fast-path hints so non-BG glBindTexture calls pay zero mutex cost
std::atomic<int> g_bg_anim_count{0};
std::atomic<GLuint> g_bg_hint0{0};
std::atomic<GLuint> g_bg_hint1{0};

void rebuild_bg_hints_locked() {
    GLuint h0 = 0, h1 = 0;
    int count = 0;
    for (const auto &kv : g_tracked_textures) {
        if (!kv.second.is_bg_anim) continue;
        if (count == 0) h0 = kv.first;
        else if (count == 1) h1 = kv.first;
        count++;
    }
    g_bg_hint0.store(h0, std::memory_order_relaxed);
    g_bg_hint1.store(h1, std::memory_order_relaxed);
    g_bg_anim_count.store(count, std::memory_order_release);
}

thread_local GLuint t_bound_tex = 0;
thread_local std::string t_last_skin_rel;
thread_local AAssetManager *t_last_mgr = nullptr;
thread_local int64_t t_last_open_ns = 0;
thread_local bool t_in_reload = false;

int64_t monotonic_ns() {
    struct timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

// ------------------------------------------------------------------ Path helpers

std::string normalize_rel_path(const char *raw) {
    if (raw == nullptr) return {};
    std::string s(raw);

    size_t i = 0;
    while (i < s.size()) {
        if (s[i] == '/') {
            ++i;
        } else if (i + 1 < s.size() && s[i] == '.' && s[i + 1] == '/') {
            i += 2;
        } else {
            break;
        }
    }
    if (i > 0) s.erase(0, i);

    if (s.rfind("assets/", 0) == 0) {
        s.erase(0, 7);
    }

    std::string out;
    out.reserve(s.size());
    bool prev_slash = false;
    for (char c : s) {
        if (c == '/') {
            if (!prev_slash) out.push_back(c);
            prev_slash = true;
        } else {
            out.push_back(c);
            prev_slash = false;
        }
    }

    if (out.empty() || out.find("..") != std::string::npos) return {};
    return out;
}

bool ends_with_ci(const std::string &s, const char *suffix) {
    const size_t slen = strlen(suffix);
    if (s.size() < slen) return false;
    const size_t off = s.size() - slen;
    for (size_t i = 0; i < slen; ++i) {
        char a = s[off + i];
        char b = suffix[i];
        if (a >= 'A' && a <= 'Z') a = static_cast<char>(a - 'A' + 'a');
        if (b >= 'A' && b <= 'Z') b = static_cast<char>(b - 'A' + 'a');
        if (a != b) return false;
    }
    return true;
}

bool file_readable(const std::string &path) {
    return !path.empty() && access(path.c_str(), R_OK) == 0;
}

enum class SlotKind {
    OTHER,
    NOTES,
    TRACK,
    EFFECTS,
    BG,
};

enum class ResolvedKind {
    NONE,
    DISK_FILE,
    GAME_ASSET,
};

struct ResolvedAsset {
    ResolvedKind kind = ResolvedKind::NONE;
    std::string target;
};

bool is_bg_jpg_rel(const std::string &rel) {
    return rel.rfind("img/bg/", 0) == 0 &&
           (ends_with_ci(rel, ".jpg") || ends_with_ci(rel, ".jpeg"));
}

SlotKind classify_slot(const std::string &rel) {
    if (rel.rfind("img/bg/", 0) == 0) {
        if (ends_with_ci(rel, ".jpg") || ends_with_ci(rel, ".jpeg") ||
            ends_with_ci(rel, "_clear.png")) {
            return SlotKind::BG;
        }
        return SlotKind::OTHER;
    }
    if (rel.rfind("models/tap_", 0) == 0 || rel.rfind("models/sfx_", 0) == 0 ||
        rel.rfind("img/note", 0) == 0) {
        return SlotKind::NOTES;
    }
    if (rel.rfind("img/track", 0) == 0 || rel == "img/lane_hit.png" ||
        rel == "img/air_input.png" || rel == "img/1080/air_input.png" ||
        rel == "img/skylabel.png" || rel == "img/1080/skylabel.png" ||
        rel.rfind("img/bg_glow", 0) == 0) {
        return SlotKind::TRACK;
    }
    if (rel.rfind("particle/", 0) == 0 || rel.rfind("img/arc_", 0) == 0 ||
        rel == "img/1080/arc_cap.png" || rel == "img/height_indicator.png" ||
        rel == "img/ingame.png" || rel.rfind("img/hit_", 0) == 0 ||
        rel == "img/touch_effect.png") {
        return SlotKind::EFFECTS;
    }
    return SlotKind::OTHER;
}

bool is_skin_eligible(const std::string &rel) {
    // Only track decoded image textures for GL hot-swap (skip XML .plist / .obj / .mtl)
    if (!ends_with_ci(rel, ".png") && !ends_with_ci(rel, ".jpg") && !ends_with_ci(rel, ".jpeg")) {
        return false;
    }
    if (classify_slot(rel) != SlotKind::OTHER) return true;

    std::string custom_root;
    {
        std::lock_guard<std::mutex> lk(g_cfg_mu);
        custom_root = g_custom_root;
    }
    return !custom_root.empty() && file_readable(custom_root + "/" + rel);
}

bool aasset_exists(AAssetManager *mgr, const std::string &rel) {
    if (mgr == nullptr || rel.empty()) return false;
    AAsset *a = ::AAssetManager_open(mgr, rel.c_str(), AASSET_MODE_UNKNOWN);
    if (a == nullptr) return false;
    ::AAsset_close(a);
    return true;
}

std::string to_lower_ascii(const std::string &s) {
    std::string out = s;
    for (char &c : out) {
        if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
    }
    return out;
}

std::string replace_all_str(std::string s, const std::string &from, const std::string &to) {
    size_t pos = 0;
    while ((pos = s.find(from, pos)) != std::string::npos) {
        s.replace(pos, from.size(), to);
        pos += to.size();
    }
    return s;
}

ResolvedAsset map_official_dark(AAssetManager *mgr, SlotKind slot,
                                const std::string &rel, const std::string &pack_root) {
    if (slot == SlotKind::NOTES) {
        if (rel == "img/note.png") return {ResolvedKind::GAME_ASSET, "img/note_dark.png"};
        if (rel == "img/note_hold.png") return {ResolvedKind::GAME_ASSET, "img/note_hold_dark.png"};
        if (rel == "img/note_hold_hi.png") return {ResolvedKind::GAME_ASSET, "img/note_hold_dark_hi.png"};
        if (rel == "models/tap_l.png") return {ResolvedKind::GAME_ASSET, "models/tap_d.png"};
        if (rel == "models/sfx_l_core.jpg") return {ResolvedKind::GAME_ASSET, "models/sfx_d_core.jpg"};
        if (rel == "models/sfx_l_note.jpg") return {ResolvedKind::GAME_ASSET, "models/sfx_d_note.jpg"};
        return {};
    }

    if (slot == SlotKind::TRACK) {
        if (rel == "img/track.png" || rel == "img/track_colorless.png" ||
            rel == "img/track_rei.png" || rel == "img/track_arcana.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_dark.png"};
        }
        if (rel == "img/track_extralane_light.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_extralane_dark.png"};
        }
        if (rel == "img/track_critical_extra_light.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_critical_extra_dark.png"};
        }
        if (rel == "img/track_critical_line_colorless.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_critical_line.png"};
        }
        if (rel == "img/bg_glow_light.png" || rel == "img/bg_glow_colorless.png") {
            return {ResolvedKind::GAME_ASSET, "img/bg_glow_dark.png"};
        }
        if (rel == "img/bg_glow_byd_light.png") {
            return {ResolvedKind::GAME_ASSET, "img/bg_glow_byd_dark.png"};
        }
        return {};
    }

    if (slot == SlotKind::EFFECTS) {
        if (rel == "particle/note_light.png" || rel == "particle/note_colorless.png") {
            return {ResolvedKind::GAME_ASSET, "particle/note_conflict.png"};
        }
        if (rel == "particle/note_mirai_light.png") {
            return {ResolvedKind::GAME_ASSET, "particle/note_mirai_conflict.png"};
        }
        if (rel == "particle/particle_arc_mirai_light.plist") {
            return {ResolvedKind::GAME_ASSET, "particle/particle_arc_mirai_conflict.plist"};
        }
        return {};
    }

    if (slot == SlotKind::BG) {
        const std::string low = to_lower_ascii(rel);
        const bool is_light_bg = (low.find("_light") != std::string::npos) ||
                                 (low.find("-light") != std::string::npos);
        if (!is_light_bg) return {};

        std::string cand = replace_all_str(low, "_light", "_conflict");
        cand = replace_all_str(cand, "-light", "-conflict");

        if (aasset_exists(mgr, cand)) {
            return {ResolvedKind::GAME_ASSET, cand};
        }
        // Handle Arcaea's occasional duplicate "img/bg/1080/1080/..." probe path
        const std::string dup = "img/bg/1080/1080/";
        if (cand.rfind(dup, 0) == 0) {
            std::string dedup = "img/bg/1080/" + cand.substr(dup.size());
            if (aasset_exists(mgr, dedup)) {
                return {ResolvedKind::GAME_ASSET, dedup};
            }
        }

        // Light-only pack fallback -> official default Conflict background
        if (ends_with_ci(low, ".jpg") || ends_with_ci(low, ".jpeg")) {
            if (aasset_exists(mgr, "img/bg/1080/base_conflict.jpg")) {
                return {ResolvedKind::GAME_ASSET, "img/bg/1080/base_conflict.jpg"};
            }
            if (aasset_exists(mgr, "img/bg/base_conflict.jpg")) {
                return {ResolvedKind::GAME_ASSET, "img/bg/base_conflict.jpg"};
            }
        } else if (ends_with_ci(low, "_clear.png")) {
            if (!pack_root.empty()) {
                std::string empty_clear = pack_root + "/bg/bg_clear_empty.png";
                if (file_readable(empty_clear)) {
                    return {ResolvedKind::DISK_FILE, empty_clear};
                }
            }
        }
        return {};
    }

    return {};
}

ResolvedAsset map_official_light(AAssetManager *mgr, SlotKind slot,
                                 const std::string &rel, const std::string &pack_root) {
    if (slot == SlotKind::NOTES) {
        if (rel == "img/note_dark.png") return {ResolvedKind::GAME_ASSET, "img/note.png"};
        if (rel == "img/note_hold_dark.png") return {ResolvedKind::GAME_ASSET, "img/note_hold.png"};
        if (rel == "img/note_hold_dark_hi.png") return {ResolvedKind::GAME_ASSET, "img/note_hold_hi.png"};
        if (rel == "models/tap_d.png") return {ResolvedKind::GAME_ASSET, "models/tap_l.png"};
        if (rel == "models/sfx_d_core.jpg") return {ResolvedKind::GAME_ASSET, "models/sfx_l_core.jpg"};
        if (rel == "models/sfx_d_note.jpg") return {ResolvedKind::GAME_ASSET, "models/sfx_l_note.jpg"};
        return {};
    }

    if (slot == SlotKind::TRACK) {
        if (rel == "img/track_dark.png" || rel == "img/track_black.png" ||
            rel == "img/track_colorless.png" || rel == "img/track_dark_vs.png" ||
            rel == "img/track_dark_nijuusei.png" || rel == "img/track_darklephon.png" ||
            rel == "img/track_finale.png" || rel == "img/track_tempestissimo.png" ||
            rel == "img/track_pentiment.png") {
            return {ResolvedKind::GAME_ASSET, "img/track.png"};
        }
        if (rel == "img/track_extralane_dark.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_extralane_light.png"};
        }
        if (rel == "img/track_critical_extra_dark.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_critical_extra_light.png"};
        }
        if (rel == "img/track_critical_line_colorless.png") {
            return {ResolvedKind::GAME_ASSET, "img/track_critical_line.png"};
        }
        if (rel == "img/bg_glow_dark.png" || rel == "img/bg_glow_colorless.png" ||
            rel == "img/bg_glow_lephon.png") {
            return {ResolvedKind::GAME_ASSET, "img/bg_glow_light.png"};
        }
        if (rel == "img/bg_glow_byd_dark.png") {
            return {ResolvedKind::GAME_ASSET, "img/bg_glow_byd_light.png"};
        }
        return {};
    }

    if (slot == SlotKind::EFFECTS) {
        if (rel == "particle/note_conflict.png" || rel == "particle/note_colorless.png") {
            return {ResolvedKind::GAME_ASSET, "particle/note_light.png"};
        }
        if (rel == "particle/note_mirai_conflict.png") {
            return {ResolvedKind::GAME_ASSET, "particle/note_mirai_light.png"};
        }
        if (rel == "particle/particle_arc_mirai_conflict.plist") {
            return {ResolvedKind::GAME_ASSET, "particle/particle_arc_mirai_light.plist"};
        }
        return {};
    }

    if (slot == SlotKind::BG) {
        const std::string low = to_lower_ascii(rel);
        const bool is_conflict_bg = (low.find("_conflict") != std::string::npos) ||
                                    (low.find("-conflict") != std::string::npos);
        if (!is_conflict_bg) return {};

        std::string cand = replace_all_str(low, "_conflict", "_light");
        cand = replace_all_str(cand, "-conflict", "-light");

        if (aasset_exists(mgr, cand)) {
            return {ResolvedKind::GAME_ASSET, cand};
        }
        const std::string dup = "img/bg/1080/1080/";
        if (cand.rfind(dup, 0) == 0) {
            std::string dedup = "img/bg/1080/" + cand.substr(dup.size());
            if (aasset_exists(mgr, dedup)) {
                return {ResolvedKind::GAME_ASSET, dedup};
            }
        }

        // Conflict-only pack fallback -> official default Light background
        if (ends_with_ci(low, ".jpg") || ends_with_ci(low, ".jpeg")) {
            if (aasset_exists(mgr, "img/bg/1080/base_light.jpg")) {
                return {ResolvedKind::GAME_ASSET, "img/bg/1080/base_light.jpg"};
            }
            if (aasset_exists(mgr, "img/bg/base_light.jpg")) {
                return {ResolvedKind::GAME_ASSET, "img/bg/base_light.jpg"};
            }
        } else if (ends_with_ci(low, "_clear.png")) {
            if (!pack_root.empty()) {
                std::string empty_clear = pack_root + "/bg/bg_clear_empty.png";
                if (file_readable(empty_clear)) {
                    return {ResolvedKind::DISK_FILE, empty_clear};
                }
            }
        }
        return {};
    }

    return {};
}

ResolvedAsset resolve_replacement(AAssetManager *mgr, const std::string &rel) {
    if (!g_enabled.load(std::memory_order_relaxed)) return {};

    std::string pack_root;
    std::string custom_root;
    std::string themes_root;
    std::string slot_src;
    const SlotKind slot = classify_slot(rel);

    {
        std::lock_guard<std::mutex> lk(g_cfg_mu);
        pack_root = g_pack_root;
        custom_root = g_custom_root;
        themes_root = g_themes_root;
        switch (slot) {
            case SlotKind::NOTES: slot_src = g_notes_src; break;
            case SlotKind::TRACK: slot_src = g_track_src; break;
            case SlotKind::EFFECTS: slot_src = g_effects_src; break;
            case SlotKind::BG: slot_src = g_bg_src; break;
            default: break;
        }
    }

    // Legacy manual file override directory (/files/arcskin_custom/<rel>) always wins if present
    if (!custom_root.empty()) {
        std::string cand = custom_root + "/" + rel;
        if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
    }

    if (slot == SlotKind::OTHER || slot_src.empty() || slot_src == "vanilla") {
        return {};
    }

    if (slot_src == "official_dark") {
        return map_official_dark(mgr, slot, rel, pack_root);
    }

    if (slot_src == "official_light") {
        return map_official_light(mgr, slot, rel, pack_root);
    }

    const char *slot_dir = "";
    switch (slot) {
        case SlotKind::NOTES: slot_dir = "notes"; break;
        case SlotKind::TRACK: slot_dir = "track"; break;
        case SlotKind::EFFECTS: slot_dir = "effects"; break;
        case SlotKind::BG: slot_dir = "bg"; break;
        default: break;
    }

    if (slot_src == "minimal") {
        if (pack_root.empty()) return {};
        if (slot == SlotKind::BG) {
            if (ends_with_ci(rel, ".jpg") || ends_with_ci(rel, ".jpeg")) {
                std::string cand = pack_root + "/bg/bg_space.jpg";
                if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
            } else if (ends_with_ci(rel, "_clear.png")) {
                std::string cand = pack_root + "/bg/bg_clear_empty.png";
                if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
            }
            return {};
        }
        std::string cand = pack_root + "/" + slot_dir + "/" + rel;
        if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
        return {};
    }

    constexpr const char *kCustomPrefix = "custom:";
    if (slot_src.rfind(kCustomPrefix, 0) == 0 && !themes_root.empty()) {
        const std::string tid = slot_src.substr(strlen(kCustomPrefix));
        if (tid.empty() || tid.find("..") != std::string::npos || tid.find('/') != std::string::npos) {
            return {};
        }
        const std::string base = themes_root + "/" + tid + "/" + slot_dir;
        if (slot == SlotKind::BG) {
            if (ends_with_ci(rel, ".jpg") || ends_with_ci(rel, ".jpeg")) {
                for (const char *name : {"/bg_custom.jpg", "/bg_custom.png", "/bg.jpg", "/bg.png"}) {
                    std::string cand = base + name;
                    if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
                }
            } else if (ends_with_ci(rel, "_clear.png")) {
                std::string cand = base + "/bg_clear.png";
                if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
                if (!pack_root.empty()) {
                    std::string empty_clear = pack_root + "/bg/bg_clear_empty.png";
                    if (file_readable(empty_clear)) return {ResolvedKind::DISK_FILE, empty_clear};
                }
            }
            return {};
        }
        std::string cand = base + "/" + rel;
        if (file_readable(cand)) return {ResolvedKind::DISK_FILE, cand};
    }

    return {};
}

bool read_entire_file(const std::string &path, std::vector<uint8_t> &out) {
    FILE *fp = fopen(path.c_str(), "rb");
    if (fp == nullptr) return false;
    if (fseek(fp, 0, SEEK_END) != 0) {
        fclose(fp);
        return false;
    }
    const long sz = ftell(fp);
    if (sz <= 0 || sz > 32 * 1024 * 1024) {
        fclose(fp);
        return false;
    }
    if (fseek(fp, 0, SEEK_SET) != 0) {
        fclose(fp);
        return false;
    }
    out.resize(static_cast<size_t>(sz));
    const size_t nread = fread(out.data(), 1, static_cast<size_t>(sz), fp);
    fclose(fp);
    if (nread != static_cast<size_t>(sz)) {
        out.clear();
        return false;
    }
    return true;
}

bool read_original_asset(AAssetManager *mgr, const std::string &rel, std::vector<uint8_t> &out) {
    if (mgr == nullptr || rel.empty()) return false;
    AAsset *asset = ::AAssetManager_open(mgr, rel.c_str(), AASSET_MODE_BUFFER);
    if (asset == nullptr) return false;
    const off_t len = ::AAsset_getLength(asset);
    if (len <= 0 || len > 32 * 1024 * 1024) {
        ::AAsset_close(asset);
        return false;
    }
    out.resize(static_cast<size_t>(len));
    size_t total = 0;
    while (total < static_cast<size_t>(len)) {
        const int r = ::AAsset_read(asset, out.data() + total, static_cast<size_t>(len) - total);
        if (r <= 0) break;
        total += static_cast<size_t>(r);
    }
    ::AAsset_close(asset);
    if (total != static_cast<size_t>(len)) {
        out.clear();
        return false;
    }
    return true;
}

void notify_java_in_game_theme_changed(bool new_enabled, const std::string &theme_id,
                                       const std::string &notes_src, const std::string &track_src,
                                       const std::string &effects_src, const std::string &bg_src,
                                       bool dynamic_bg) {
    if (g_jvm == nullptr || g_bridge_cls == nullptr || g_on_theme_changed_mid == nullptr) return;
    JNIEnv *env = nullptr;
    bool attached = false;
    const jint res = g_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    } else if (res != JNI_OK || env == nullptr) {
        return;
    }
    jstring j_tid = env->NewStringUTF(theme_id.c_str());
    jstring j_n = env->NewStringUTF(notes_src.c_str());
    jstring j_t = env->NewStringUTF(track_src.c_str());
    jstring j_e = env->NewStringUTF(effects_src.c_str());
    jstring j_b = env->NewStringUTF(bg_src.c_str());
    env->CallStaticVoidMethod(g_bridge_cls, g_on_theme_changed_mid,
                              new_enabled ? JNI_TRUE : JNI_FALSE,
                              j_tid, j_n, j_t, j_e, j_b,
                              dynamic_bg ? JNI_TRUE : JNI_FALSE);
    if (j_tid) env->DeleteLocalRef(j_tid);
    if (j_n) env->DeleteLocalRef(j_n);
    if (j_t) env->DeleteLocalRef(j_t);
    if (j_e) env->DeleteLocalRef(j_e);
    if (j_b) env->DeleteLocalRef(j_b);
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) g_jvm->DetachCurrentThread();
}

// ------------------------------------------------------------------ Live GL Hot-Swap

void hot_swap_all_textures_on_gl_thread(GLuint restore_tex) {
    if (g_jvm == nullptr || g_bridge_cls == nullptr || g_decode_mid == nullptr) return;

    std::vector<std::pair<GLuint, TrackedTexture>> snapshot;
    {
        std::lock_guard<std::mutex> lk(g_tex_mu);
        if (g_tracked_textures.empty()) return;
        snapshot.reserve(g_tracked_textures.size());
        for (const auto &kv : g_tracked_textures) {
            snapshot.push_back(kv);
        }
    }

    JNIEnv *env = nullptr;
    bool attached = false;
    const jint env_res = g_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (env_res == JNI_EDETACHED) {
        if (g_jvm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    } else if (env_res != JNI_OK || env == nullptr) {
        return;
    }

    GLint prev_unpack = 4;
    ::glGetIntegerv(GL_UNPACK_ALIGNMENT, &prev_unpack);
    ::glPixelStorei(GL_UNPACK_ALIGNMENT, 4);

    int swapped = 0;
    std::vector<uint8_t> encoded;
    for (const auto &item : snapshot) {
        const GLuint tex_id = item.first;
        const TrackedTexture &info = item.second;
        if (info.width <= 0 || info.height <= 0) continue;

        encoded.clear();
        const ResolvedAsset res = resolve_replacement(info.mgr, info.rel);
        bool ok_bytes = false;
        if (res.kind == ResolvedKind::DISK_FILE) {
            ok_bytes = read_entire_file(res.target, encoded);
        } else if (res.kind == ResolvedKind::GAME_ASSET) {
            ok_bytes = read_original_asset(info.mgr, res.target, encoded);
        } else {
            ok_bytes = read_original_asset(info.mgr, info.rel, encoded);
        }
        if (!ok_bytes || encoded.empty()) continue;

        jbyteArray j_enc = env->NewByteArray(static_cast<jsize>(encoded.size()));
        if (j_enc == nullptr) continue;
        env->SetByteArrayRegion(j_enc, 0, static_cast<jsize>(encoded.size()),
                                reinterpret_cast<const jbyte *>(encoded.data()));

        auto j_rgba = static_cast<jbyteArray>(
                env->CallStaticObjectMethod(g_bridge_cls, g_decode_mid,
                                            j_enc, info.width, info.height));
        env->DeleteLocalRef(j_enc);

        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            if (j_rgba != nullptr) env->DeleteLocalRef(j_rgba);
            continue;
        }
        if (j_rgba == nullptr) continue;

        const jsize rgba_len = env->GetArrayLength(j_rgba);
        const jsize expect_len = info.width * info.height * 4;
        if (rgba_len == expect_len) {
            jbyte *pixels = env->GetByteArrayElements(j_rgba, nullptr);
            if (pixels != nullptr) {
                ::glBindTexture(GL_TEXTURE_2D, tex_id);
                ::glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, info.width, info.height, 0,
                               GL_RGBA, GL_UNSIGNED_BYTE, pixels);
                env->ReleaseByteArrayElements(j_rgba, pixels, JNI_ABORT);
                swapped++;
            }
        }
        env->DeleteLocalRef(j_rgba);
    }

    ::glPixelStorei(GL_UNPACK_ALIGNMENT, prev_unpack);
    ::glBindTexture(GL_TEXTURE_2D, restore_tex);

    // Reset animated BG FBO allocation state so toggling ON/OFF re-syncs cleanly
    {
        std::lock_guard<std::mutex> lk(g_tex_mu);
        for (auto &kv : g_tracked_textures) {
            if (kv.second.is_bg_anim) {
                kv.second.anim_allocated = false;
                kv.second.last_anim_ns = 0;
            }
        }
    }

    if (attached) g_jvm->DetachCurrentThread();

    g_hotswap_count.fetch_add(swapped, std::memory_order_relaxed);
    LOGI("Hot-swapped %d/%zu live GL texture(s) (enabled=%d)",
         swapped, snapshot.size(), g_enabled.load(std::memory_order_relaxed) ? 1 : 0);
}

// ------------------------------------------------------------------ GPU Dynamic Space Background
//
// Renders a 60/120fps procedural cosmic night-sky shader (deep sapphire nebulae,
// flowing aurora curtains, swaying apex god-rays, breathing horizon aura,
// multi-layer drifting bokeh stardust, and occasional shooting stars) directly
// into Arcaea's tracked gameplay background GL texture via an offscreen FBO.
// Cocos2d-x continues to draw the background sprite natively, preserving fades,
// pause dimming, brightness settings, camera shakes, and 4:3/16:9 framing.

using GlGenVertexArraysFn = void (*)(GLsizei, GLuint *);
using GlBindVertexArrayFn = void (*)(GLuint);

constexpr GLenum kGlVertexArrayBinding = 0x85B5;  // GL_VERTEX_ARRAY_BINDING_OES / GLES3

struct AnimBgRenderer {
    EGLContext ctx = EGL_NO_CONTEXT;
    GLuint prog = 0;
    GLuint fbo = 0;
    GLuint vbo = 0;
    GLuint vao = 0;
    GLint u_time = -1;
    GLint u_res = -1;
    bool vao_supported = false;
    bool failed = false;
    int64_t start_ns = 0;
    GlGenVertexArraysFn gen_vaos = nullptr;
    GlBindVertexArrayFn bind_vao = nullptr;
};

AnimBgRenderer g_anim;

const char *kBgVertSrc = R"GLSL(
attribute vec2 a_pos;
void main() {
    gl_Position = vec4(a_pos, 0.0, 1.0);
}
)GLSL";

const char *kBgFragSrc = R"GLSL(
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif

uniform float u_time;
uniform vec2 u_res;

vec2 hash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

float hash21(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

// Single-cell procedural star / floating bokeh layer (zero loops, zero seam clip)
float particleLayer(vec2 p, float scale, float t, float driftY, float swayAmp,
                    float coreR, float haloR, float density, vec2 seedOff) {
    vec2 q = p * scale;
    q.y += t * driftY;  // upward drift on screen (uv.y = 0 at top)
    vec2 id = floor(q);
    vec2 gv = fract(q) - 0.5;
    vec2 r1 = hash22(id + seedOff);
    if (r1.x > density) return 0.0;
    vec2 r2 = hash22(id + seedOff + vec2(37.2, 91.7));

    float ph = r2.x * 6.2831853;
    float sp = 0.35 + r2.y * 0.65;
    vec2 center = (r1 - 0.5) * 0.32;
    center.x += sin(t * sp + ph) * swayAmp;
    center.y += cos(t * sp * 0.72 + ph) * (swayAmp * 0.45);

    float d = length(gv - center);
    float tw = 0.45 + 0.55 * sin(t * (0.85 + sp * 1.35) + ph * 1.7);
    float sz = 0.68 + 0.55 * r2.y;
    float c = smoothstep(coreR * sz, 0.0, d);
    float h = smoothstep(haloR * sz, 0.0, d);
    float edgeFade = smoothstep(0.50, 0.35, max(abs(gv.x), abs(gv.y)));
    return (c * 0.92 + h * h * 0.45) * tw * edgeFade;
}

void main() {
    // In Cocos2d-x GL texture coordinates, row 0 (gl_FragCoord.y = 0) is TOP of screen.
    vec2 uv = gl_FragCoord.xy / u_res;
    float aspect = u_res.x / u_res.y;
    vec2 p = vec2((uv.x - 0.5) * aspect, uv.y);
    float t = u_time;

    // 1. Deep midnight-blue base gradient matching arcaea-sim (#0a1227 -> #071021 -> #03060f)
    vec3 cTop = vec3(0.039, 0.071, 0.153);
    vec3 cMid = vec3(0.027, 0.063, 0.129);
    vec3 cBot = vec3(0.012, 0.024, 0.059);
    vec3 col = uv.y < 0.42
        ? mix(cTop, cMid, uv.y / 0.42)
        : mix(cMid, cBot, (uv.y - 0.42) / 0.58);

    // 2. Slowly drifting & breathing cosmic nebula clouds
    vec2 neb1Pos = vec2(0.035 * sin(t * 0.19), 0.23 + 0.022 * cos(t * 0.14));
    float neb1 = exp(-dot(p - neb1Pos, p - neb1Pos) * 3.1);
    col += vec3(0.149, 0.290, 0.604) * neb1 * (0.50 + 0.10 * sin(t * 0.42));

    vec2 neb2Pos = vec2(-0.42 * aspect + 0.05 * cos(t * 0.12), 0.63 + 0.03 * sin(t * 0.16));
    float neb2 = exp(-dot(p - neb2Pos, p - neb2Pos) * 3.8);
    col += vec3(0.088, 0.195, 0.455) * neb2 * (0.34 + 0.07 * cos(t * 0.31 + 1.1));

    vec2 neb3Pos = vec2(0.42 * aspect + 0.05 * sin(t * 0.13), 0.59 + 0.03 * cos(t * 0.11));
    float neb3 = exp(-dot(p - neb3Pos, p - neb3Pos) * 3.9);
    col += vec3(0.175, 0.152, 0.445) * neb3 * (0.33 + 0.07 * sin(t * 0.29 + 2.3));

    // 3. Flowing silk aurora curtains across upper-mid sky
    float wave1 = 0.26 + 0.055 * sin(p.x * 2.2 + t * 0.34) + 0.028 * cos(p.x * 4.7 - t * 0.24);
    float band1 = exp(-pow((uv.y - wave1) * 7.2, 2.0));
    float shimmer1 = 0.55 + 0.45 * sin(p.x * 5.2 - t * 0.55 + uv.y * 4.0);
    col += vec3(0.12, 0.38, 0.84) * band1 * shimmer1 * 0.19 * smoothstep(0.0, 0.22, uv.y);

    float wave2 = 0.33 + 0.048 * cos(p.x * 2.8 - t * 0.27 + 1.4) + 0.024 * sin(p.x * 5.8 + t * 0.31);
    float band2 = exp(-pow((uv.y - wave2) * 8.0, 2.0));
    float shimmer2 = 0.55 + 0.45 * cos(p.x * 4.4 + t * 0.46);
    col += vec3(0.24, 0.22, 0.72) * band2 * shimmer2 * 0.14 * smoothstep(0.0, 0.24, uv.y);

    // 4. Gently swaying volumetric diagonal light shafts fanning from track apex
    vec2 fromApex = p - vec2(0.0, 0.11);
    float rApex = length(fromApex) + 0.001;
    float ang = atan(fromApex.x, max(0.02, fromApex.y));
    float rays = 0.5 + 0.5 * sin(ang * 6.0 + t * 0.22);
    rays *= 0.5 + 0.5 * sin(ang * 10.5 - t * 0.17 + 1.3);
    float rayMask = smoothstep(0.08, 0.32, uv.y) * smoothstep(0.96, 0.36, uv.y) *
                    exp(-rApex * 1.15);
    col += vec3(0.28, 0.50, 0.92) * pow(rays, 2.4) * rayMask * 0.13;

    // 5. Breathing horizon vanishing-point aura & delicate horizon mist
    vec2 hCenter = vec2(0.0, 0.37);
    float hDist = length((p - hCenter) * vec2(0.85, 1.35));
    float pulse = pow(0.5 + 0.5 * sin(t * 1.45), 2.2);
    float aura = exp(-hDist * hDist * 6.5);
    col += vec3(0.28, 0.50, 0.92) * aura * (0.13 + 0.08 * pulse);

    float hLine = exp(-abs(uv.y - 0.37) * 85.0) * exp(-abs(p.x) * 1.1);
    col += vec3(0.45, 0.74, 1.0) * hLine * (0.09 + 0.05 * pulse);

    // 6. Multi-layer parallax twinkling stars & floating bokeh dust
    float starsFar = particleLayer(p, 17.5, t, 0.05, 0.015, 0.036, 0.075, 0.58, vec2(1.7, 5.3));
    float dustMid  = particleLayer(p, 9.2,  t, 0.16, 0.065, 0.045, 0.125, 0.52, vec2(19.4, 3.1));
    float bokehA   = particleLayer(p, 4.6,  t, 0.22, 0.080, 0.052, 0.220, 0.48, vec2(43.1, 12.8));
    float bokehB   = particleLayer(p + vec2(0.11, 0.09), 3.7, t, 0.31, 0.085, 0.058, 0.240, 0.42, vec2(77.9, 64.2));

    float skyMask = smoothstep(1.02, 0.72, uv.y);
    col += vec3(0.77, 0.87, 1.00) * starsFar * 0.48 * skyMask;
    col += vec3(0.74, 0.86, 1.00) * dustMid  * 0.44 * skyMask;
    col += vec3(0.78, 0.90, 1.00) * bokehA   * 0.36 * skyMask;
    col += vec3(0.66, 0.84, 1.00) * bokehB   * 0.30 * skyMask;

    // 7. Subtle periodic stardust shooting star in upper sky
    float mPeriod = 7.5;
    float mCycle = floor(t / mPeriod);
    float mPhase = fract(t / mPeriod);
    if (mPhase < 0.22) {
        float u = mPhase / 0.22;
        vec2 mr = hash22(vec2(mCycle, 17.3));
        float dirX = mr.x > 0.5 ? 1.0 : -1.0;
        vec2 mStart = vec2(mix(-0.48, 0.48, mr.x) * aspect, mix(0.06, 0.24, mr.y));
        vec2 mVel = normalize(vec2(dirX * 0.92, 0.38));
        vec2 mHead = mStart + mVel * (u * 0.74);
        vec2 mRel = p - mHead;
        float along = dot(mRel, -mVel);
        float perp = abs(dot(mRel, vec2(-mVel.y, mVel.x)));
        float tail = smoothstep(0.20, 0.0, along) * step(0.0, along);
        float mCore = exp(-perp * 400.0) * tail;
        float mHalo = exp(-perp * 85.0) * tail * 0.26;
        float mTip = exp(-length(mRel) * 105.0) * 0.85;
        float mEnv = sin(u * 3.14159265);
        col += vec3(0.82, 0.93, 1.0) * (mCore + mHalo + mTip) * mEnv * 0.55;
    }

    // 8. Soft vignette + top/bottom HUD legibility shading (matches arcaea-sim)
    float vigD = length((uv - vec2(0.5, 0.48)) * vec2(1.05, 1.0));
    col *= 1.0 - smoothstep(0.32, 0.92, vigD) * 0.54;
    col *= 1.0 - smoothstep(0.18, 0.0, uv.y) * 0.46;
    col *= 1.0 - smoothstep(0.78, 1.0, uv.y) * 0.52;

    // Tiny dither to eliminate 8-bit gradient banding
    col += (hash21(gl_FragCoord.xy + fract(t * 13.7)) - 0.5) / 255.0;

    gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
)GLSL";

GLuint compile_shader(GLenum type, const char *src) {
    GLuint sh = ::glCreateShader(type);
    if (sh == 0) return 0;
    ::glShaderSource(sh, 1, &src, nullptr);
    ::glCompileShader(sh);
    GLint ok = 0;
    ::glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char buf[512];
        ::glGetShaderInfoLog(sh, sizeof(buf), nullptr, buf);
        LOGE("Dynamic BG shader compile failed (type=0x%x): %s", type, buf);
        ::glDeleteShader(sh);
        return 0;
    }
    return sh;
}

bool ensure_anim_gl_ready() {
    EGLContext cur = ::eglGetCurrentContext();
    if (cur == EGL_NO_CONTEXT) return false;

    if (g_anim.ctx != cur) {
        // EGL context changed (startup or resume after background): re-create GL objects
        g_anim.ctx = cur;
        g_anim.prog = 0;
        g_anim.fbo = 0;
        g_anim.vbo = 0;
        g_anim.vao = 0;
        g_anim.u_time = -1;
        g_anim.u_res = -1;
        g_anim.failed = false;
        if (g_anim.start_ns == 0) g_anim.start_ns = monotonic_ns();
        std::lock_guard<std::mutex> lk(g_tex_mu);
        for (auto &kv : g_tracked_textures) {
            kv.second.anim_allocated = false;
            kv.second.last_anim_ns = 0;
        }
    }

    if (g_anim.failed) return false;
    if (g_anim.prog != 0 && g_anim.fbo != 0 && g_anim.vbo != 0) return true;

    // Resolve optional VAO procs once
    if (g_anim.gen_vaos == nullptr) {
        g_anim.gen_vaos = reinterpret_cast<GlGenVertexArraysFn>(
                ::eglGetProcAddress("glGenVertexArraysOES"));
        g_anim.bind_vao = reinterpret_cast<GlBindVertexArrayFn>(
                ::eglGetProcAddress("glBindVertexArrayOES"));
        if (g_anim.gen_vaos == nullptr || g_anim.bind_vao == nullptr) {
            g_anim.gen_vaos = reinterpret_cast<GlGenVertexArraysFn>(
                    ::eglGetProcAddress("glGenVertexArrays"));
            g_anim.bind_vao = reinterpret_cast<GlBindVertexArrayFn>(
                    ::eglGetProcAddress("glBindVertexArray"));
        }
        g_anim.vao_supported = (g_anim.gen_vaos != nullptr && g_anim.bind_vao != nullptr);
    }

    GLuint vs = compile_shader(GL_VERTEX_SHADER, kBgVertSrc);
    GLuint fs = compile_shader(GL_FRAGMENT_SHADER, kBgFragSrc);
    if (vs == 0 || fs == 0) {
        if (vs) ::glDeleteShader(vs);
        if (fs) ::glDeleteShader(fs);
        g_anim.failed = true;
        return false;
    }

    GLuint prog = ::glCreateProgram();
    ::glAttachShader(prog, vs);
    ::glAttachShader(prog, fs);
    ::glBindAttribLocation(prog, 0, "a_pos");
    ::glLinkProgram(prog);
    ::glDeleteShader(vs);
    ::glDeleteShader(fs);

    GLint linked = 0;
    ::glGetProgramiv(prog, GL_LINK_STATUS, &linked);
    if (!linked) {
        char buf[512];
        ::glGetProgramInfoLog(prog, sizeof(buf), nullptr, buf);
        LOGE("Dynamic BG program link failed: %s", buf);
        ::glDeleteProgram(prog);
        g_anim.failed = true;
        return false;
    }

    g_anim.prog = prog;
    g_anim.u_time = ::glGetUniformLocation(prog, "u_time");
    g_anim.u_res = ::glGetUniformLocation(prog, "u_res");

    ::glGenFramebuffers(1, &g_anim.fbo);
    ::glGenBuffers(1, &g_anim.vbo);

    // Save/restore VAO & VBO while initializing quad geometry
    GLint prev_vao = 0;
    if (g_anim.vao_supported) {
        ::glGetIntegerv(kGlVertexArrayBinding, &prev_vao);
        g_anim.gen_vaos(1, &g_anim.vao);
        g_anim.bind_vao(g_anim.vao);
    }
    GLint prev_vbo = 0;
    ::glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prev_vbo);

    static const GLfloat kQuadVerts[8] = {
            -1.0f, -1.0f,
             1.0f, -1.0f,
            -1.0f,  1.0f,
             1.0f,  1.0f,
    };
    ::glBindBuffer(GL_ARRAY_BUFFER, g_anim.vbo);
    ::glBufferData(GL_ARRAY_BUFFER, sizeof(kQuadVerts), kQuadVerts, GL_STATIC_DRAW);
    if (g_anim.vao_supported && g_anim.vao != 0) {
        ::glEnableVertexAttribArray(0);
        ::glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
        g_anim.bind_vao(static_cast<GLuint>(prev_vao));
    }
    ::glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prev_vbo));

    LOGI("Initialized GPU Dynamic Space Background shader (prog=%u, fbo=%u, vao=%u)",
         g_anim.prog, g_anim.fbo, g_anim.vao);
    return true;
}

void maybe_render_dynamic_bg(GLuint tex_id) {
    // Ultra-fast lock-free reject for 99% of binds (notes, track, UI, fonts)
    const int bg_cnt = g_bg_anim_count.load(std::memory_order_acquire);
    if (bg_cnt <= 0) return;
    if (bg_cnt <= 2 &&
        tex_id != g_bg_hint0.load(std::memory_order_relaxed) &&
        tex_id != g_bg_hint1.load(std::memory_order_relaxed)) {
        return;
    }

    const int64_t now_ns = monotonic_ns();
    GLsizei orig_w = 0, orig_h = 0;
    GLsizei anim_w = 0, anim_h = 0;
    bool need_alloc = false;
    std::string rel_copy;

    {
        std::lock_guard<std::mutex> lk(g_tex_mu);
        auto it = g_tracked_textures.find(tex_id);
        if (it == g_tracked_textures.end() || !it->second.is_bg_anim) return;
        TrackedTexture &info = it->second;
        // Cap update cadence to ~120 Hz (>= 8ms) so multiple binds in one frame only render once
        if (info.last_anim_ns != 0 && (now_ns - info.last_anim_ns) < 8000000LL) return;

        orig_w = info.width;
        orig_h = info.height;
        if (!info.anim_allocated) {
            constexpr GLsizei kMaxDim = 960;
            if (orig_w >= orig_h) {
                anim_w = (orig_w > kMaxDim) ? kMaxDim : orig_w;
                anim_h = static_cast<GLsizei>(
                        (static_cast<int64_t>(anim_w) * orig_h + orig_w / 2) / orig_w);
            } else {
                anim_h = (orig_h > kMaxDim) ? kMaxDim : orig_h;
                anim_w = static_cast<GLsizei>(
                        (static_cast<int64_t>(anim_h) * orig_w + orig_h / 2) / orig_h);
            }
            anim_w = (anim_w + 3) & ~3;
            anim_h = (anim_h + 3) & ~3;
            if (anim_w < 64) anim_w = 64;
            if (anim_h < 64) anim_h = 64;
            need_alloc = true;
            rel_copy = info.rel;
        } else {
            anim_w = info.anim_w;
            anim_h = info.anim_h;
        }
    }

    if (!ensure_anim_gl_ready()) return;

    // Save all GL state touched by the offscreen FBO pass
    GLint prev_fbo = 0;
    GLint prev_vp[4] = {0, 0, 0, 0};
    GLint prev_prog = 0;
    GLint prev_active_tex = GL_TEXTURE0;
    GLint prev_tex_2d = 0;
    GLint prev_vao = 0;
    GLint prev_vbo = 0;
    GLint prev_attr0_enabled = 0;
    GLint prev_attr0_size = 4;
    GLint prev_attr0_type = GL_FLOAT;
    GLint prev_attr0_norm = GL_FALSE;
    GLint prev_attr0_stride = 0;
    GLint prev_attr0_buf = 0;
    void *prev_attr0_ptr = nullptr;

    ::glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prev_fbo);
    ::glGetIntegerv(GL_VIEWPORT, prev_vp);
    ::glGetIntegerv(GL_CURRENT_PROGRAM, &prev_prog);
    ::glGetIntegerv(GL_ACTIVE_TEXTURE, &prev_active_tex);
    ::glGetIntegerv(GL_TEXTURE_BINDING_2D, &prev_tex_2d);

    const GLboolean prev_blend = ::glIsEnabled(GL_BLEND);
    const GLboolean prev_depth = ::glIsEnabled(GL_DEPTH_TEST);
    const GLboolean prev_cull = ::glIsEnabled(GL_CULL_FACE);
    const GLboolean prev_scissor = ::glIsEnabled(GL_SCISSOR_TEST);
    const GLboolean prev_stencil = ::glIsEnabled(GL_STENCIL_TEST);
    GLboolean prev_cmask[4] = {GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE};
    ::glGetBooleanv(GL_COLOR_WRITEMASK, prev_cmask);

    if (g_anim.vao_supported && g_anim.vao != 0) {
        ::glGetIntegerv(kGlVertexArrayBinding, &prev_vao);
    } else {
        ::glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prev_vbo);
        ::glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_ENABLED, &prev_attr0_enabled);
        ::glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_SIZE, &prev_attr0_size);
        ::glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_TYPE, &prev_attr0_type);
        ::glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_NORMALIZED, &prev_attr0_norm);
        ::glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_STRIDE, &prev_attr0_stride);
        ::glGetVertexAttribiv(0, GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING, &prev_attr0_buf);
        ::glGetVertexAttribPointerv(0, GL_VERTEX_ATTRIB_ARRAY_POINTER, &prev_attr0_ptr);
    }

    if (need_alloc) {
        ::glBindTexture(GL_TEXTURE_2D, tex_id);
        ::glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, anim_w, anim_h, 0,
                       GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        ::glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        ::glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        ::glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        ::glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }

    // Unbind texture before attaching to FBO to avoid texture-feedback hazard
    ::glBindTexture(GL_TEXTURE_2D, 0);
    ::glBindFramebuffer(GL_FRAMEBUFFER, g_anim.fbo);
    ::glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex_id, 0);

    bool ok = true;
    if (need_alloc) {
        const GLenum status = ::glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            LOGE("Dynamic BG FBO incomplete (status=0x%x) for tex=%u — falling back to static BG",
                 status, tex_id);
            g_anim.failed = true;
            g_reload_pending.store(true, std::memory_order_release);
            ok = false;
        } else {
            LOGI("Dynamic BG active for %s (tex=%u, %dx%d -> %dx%d FBO)",
                 rel_copy.c_str(), tex_id, orig_w, orig_h, anim_w, anim_h);
        }
    }

    if (ok) {
        ::glViewport(0, 0, anim_w, anim_h);
        if (prev_blend) ::glDisable(GL_BLEND);
        if (prev_depth) ::glDisable(GL_DEPTH_TEST);
        if (prev_cull) ::glDisable(GL_CULL_FACE);
        if (prev_scissor) ::glDisable(GL_SCISSOR_TEST);
        if (prev_stencil) ::glDisable(GL_STENCIL_TEST);
        ::glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);

        ::glUseProgram(g_anim.prog);
        const float elapsed = static_cast<float>((now_ns - g_anim.start_ns) * 1e-9);
        ::glUniform1f(g_anim.u_time, elapsed);
        ::glUniform2f(g_anim.u_res, static_cast<float>(anim_w), static_cast<float>(anim_h));

        if (g_anim.vao_supported && g_anim.vao != 0) {
            g_anim.bind_vao(g_anim.vao);
        } else {
            ::glBindBuffer(GL_ARRAY_BUFFER, g_anim.vbo);
            ::glEnableVertexAttribArray(0);
            ::glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
        }

        ::glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    // Detach render target before Cocos2d samples tex_id
    ::glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);

    // Restore every piece of saved GL state
    if (g_anim.vao_supported && g_anim.vao != 0) {
        g_anim.bind_vao(static_cast<GLuint>(prev_vao));
    } else {
        ::glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prev_attr0_buf));
        ::glVertexAttribPointer(0, prev_attr0_size, static_cast<GLenum>(prev_attr0_type),
                                static_cast<GLboolean>(prev_attr0_norm),
                                prev_attr0_stride, prev_attr0_ptr);
        if (!prev_attr0_enabled) ::glDisableVertexAttribArray(0);
        ::glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prev_vbo));
    }

    ::glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prev_fbo));
    ::glViewport(prev_vp[0], prev_vp[1], prev_vp[2], prev_vp[3]);
    ::glUseProgram(static_cast<GLuint>(prev_prog));
    ::glActiveTexture(static_cast<GLenum>(prev_active_tex));
    ::glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prev_tex_2d));
    ::glColorMask(prev_cmask[0], prev_cmask[1], prev_cmask[2], prev_cmask[3]);
    if (prev_blend) ::glEnable(GL_BLEND);
    if (prev_depth) ::glEnable(GL_DEPTH_TEST);
    if (prev_cull) ::glEnable(GL_CULL_FACE);
    if (prev_scissor) ::glEnable(GL_SCISSOR_TEST);
    if (prev_stencil) ::glEnable(GL_STENCIL_TEST);

    if (ok) {
        std::lock_guard<std::mutex> lk(g_tex_mu);
        auto it = g_tracked_textures.find(tex_id);
        if (it != g_tracked_textures.end()) {
            it->second.anim_allocated = true;
            it->second.anim_w = anim_w;
            it->second.anim_h = anim_h;
            it->second.last_anim_ns = now_ns;
        }
    }
}

// ------------------------------------------------------------------ Native Visual Settings Integration
//
// Hooks SettingsLayerTabContent's addChild(Node*) vtable slot in .data.rel.ro
// (pure data pointer swap — zero .text modification). When the Visual tab adds
// its PageView, we create a native SettingsLayerV2TextToggle widget and append
// it cleanly to the Visual tab's PageView right before page dots are built.

struct Vec2f {
    float x;
    float y;
};

struct RawVec {
    void **begin;
    void **end;
    void **cap;
};

struct ArcFuncObj {
    const void *const *vtable;
    uintptr_t tag;
};

struct alignas(16) ArcStdFunc {
    uint8_t buf[32];
    void *f;
};

static_assert(sizeof(ArcStdFunc) == 48, "Expected 48-byte libc++ std::function");

// Matches libcocos2dcpp.so libc++ __function::__base 8-slot vtable ABI:
// [0]=dtor, [1]=deleting_dtor, [2]=clone(), [3]=clone(dst),
// [4]=destroy(), [5]=destroy_deallocate(), [6]=operator(), [7]=target()
void func_noop_dtor(void *) {}
void func_delete(void *p) { delete static_cast<ArcFuncObj *>(p); }
void *func_target(void *, const void *) { return nullptr; }

extern const void *const kGetterVtable[8];
extern const void *const kSetterVtable[8];

void *getter_clone_heap(void *self) {
    auto *copy = new ArcFuncObj();
    *copy = *static_cast<ArcFuncObj *>(self);
    return copy;
}
void getter_clone_inplace(void *self, void *dst) {
    *static_cast<ArcFuncObj *>(dst) = *static_cast<ArcFuncObj *>(self);
}
int getter_invoke(void *) {
    if (!g_enabled.load(std::memory_order_relaxed)) return 0;
    std::lock_guard<std::mutex> lk(g_cfg_mu);
    const bool cur_dyn = g_dynamic_bg.load(std::memory_order_relaxed);
    for (size_t i = 0; i < g_menu_presets.size(); ++i) {
        const auto &p = g_menu_presets[i];
        if (p.notes_src == g_notes_src &&
            p.track_src == g_track_src &&
            p.effects_src == g_effects_src &&
            p.bg_src == g_bg_src &&
            (p.bg_src != "minimal" || p.dynamic_bg == cur_dyn)) {
            return static_cast<int>(i + 1);
        }
    }
    return g_menu_presets.empty() ? 0 : 1;
}

void *setter_clone_heap(void *self) {
    auto *copy = new ArcFuncObj();
    *copy = *static_cast<ArcFuncObj *>(self);
    return copy;
}
void setter_clone_inplace(void *self, void *dst) {
    *static_cast<ArcFuncObj *>(dst) = *static_cast<ArcFuncObj *>(self);
}
void setter_invoke(void *, int *idx_ptr) {
    const int idx = (idx_ptr != nullptr) ? *idx_ptr : 1;
    bool new_en = false;
    std::string tid, ns, ts, es, bs;
    bool dyn = false;

    {
        std::lock_guard<std::mutex> lk(g_cfg_mu);
        if (idx <= 0) {
            new_en = false;
            g_enabled.store(false, std::memory_order_relaxed);
        } else {
            const size_t pi = static_cast<size_t>(idx - 1);
            if (pi < g_menu_presets.size()) {
                const auto &p = g_menu_presets[pi];
                new_en = true;
                g_enabled.store(true, std::memory_order_relaxed);
                g_active_theme_id = p.id;
                g_notes_src = p.notes_src;
                g_track_src = p.track_src;
                g_effects_src = p.effects_src;
                g_bg_src = p.bg_src;
                g_dynamic_bg.store(p.dynamic_bg, std::memory_order_relaxed);
            } else {
                new_en = true;
                g_enabled.store(true, std::memory_order_relaxed);
            }
        }
        tid = g_active_theme_id;
        ns = g_notes_src;
        ts = g_track_src;
        es = g_effects_src;
        bs = g_bg_src;
        dyn = g_dynamic_bg.load(std::memory_order_relaxed);
        refresh_dynamic_bg_flag_locked();
    }

    g_reload_pending.store(true, std::memory_order_release);
    notify_java_in_game_theme_changed(new_en, tid, ns, ts, es, bs, dyn);
    LOGI("In-game Visual Settings switched theme -> idx=%d enabled=%d theme=%s (notes=%s bg=%s dyn=%d)",
         idx, new_en ? 1 : 0, tid.c_str(), ns.c_str(), bs.c_str(), dyn ? 1 : 0);
}

const void *const kGetterVtable[8] = {
        reinterpret_cast<const void *>(&func_noop_dtor),
        reinterpret_cast<const void *>(&func_delete),
        reinterpret_cast<const void *>(&getter_clone_heap),
        reinterpret_cast<const void *>(&getter_clone_inplace),
        reinterpret_cast<const void *>(&func_noop_dtor),
        reinterpret_cast<const void *>(&func_delete),
        reinterpret_cast<const void *>(&getter_invoke),
        reinterpret_cast<const void *>(&func_target),
};

const void *const kSetterVtable[8] = {
        reinterpret_cast<const void *>(&func_noop_dtor),
        reinterpret_cast<const void *>(&func_delete),
        reinterpret_cast<const void *>(&setter_clone_heap),
        reinterpret_cast<const void *>(&setter_clone_inplace),
        reinterpret_cast<const void *>(&func_noop_dtor),
        reinterpret_cast<const void *>(&func_delete),
        reinterpret_cast<const void *>(&setter_invoke),
        reinterpret_cast<const void *>(&func_target),
};

ArcStdFunc make_arc_func(const void *const *vtable) {
    ArcStdFunc fn{};
    auto *obj = reinterpret_cast<ArcFuncObj *>(fn.buf);
    obj->vtable = vtable;
    obj->tag = 0;
    fn.f = fn.buf;
    return fn;
}

using AddChildFn = void (*)(void *, void *);
using GetItemsFn = RawVec *(*)(void *);
using AddPageFn = void (*)(void *, void *);
using LayoutCreateFn = void *(*)();
using TextToggleCreateFn = void *(*)(
        const std::string &title,
        const std::string &desc,
        const std::string &sub,
        const ArcStdFunc &setter,
        const std::vector<std::string> &options,
        const ArcStdFunc &getter,
        int flag);

void *g_vt_tab_content = nullptr;
void *g_vt_text_toggle = nullptr;
size_t g_pv_off = 0;
AddChildFn g_orig_tab_add_child = nullptr;
GetItemsFn g_pv_get_items = nullptr;
AddPageFn g_pv_add_page = nullptr;
LayoutCreateFn g_layout_create = nullptr;
TextToggleCreateFn g_text_toggle_create = nullptr;

inline void **obj_vtable(void *obj) {
    return *reinterpret_cast<void ***>(obj);
}

inline RawVec *node_get_children(void *node) {
    using Fn = RawVec *(*)(void *);
    return reinterpret_cast<Fn>(obj_vtable(node)[0x220 / 8])(node);
}

inline const Vec2f *node_get_content_size(void *node) {
    using Fn = const Vec2f *(*)(void *);
    return reinterpret_cast<Fn>(obj_vtable(node)[0x148 / 8])(node);
}

inline void node_set_content_size(void *node, const Vec2f &sz) {
    using Fn = void (*)(void *, const Vec2f *);
    reinterpret_cast<Fn>(obj_vtable(node)[0x140 / 8])(node, &sz);
}

inline const Vec2f *node_get_anchor(void *node) {
    using Fn = const Vec2f *(*)(void *);
    return reinterpret_cast<Fn>(obj_vtable(node)[0x130 / 8])(node);
}

inline void node_set_anchor(void *node, const Vec2f &ap) {
    using Fn = void (*)(void *, const Vec2f *);
    reinterpret_cast<Fn>(obj_vtable(node)[0x128 / 8])(node, &ap);
}

inline float node_get_scale_x(void *node) {
    using Fn = float (*)(void *);
    return reinterpret_cast<Fn>(obj_vtable(node)[0x58 / 8])(node);
}

inline void node_set_position(void *node, const Vec2f &pos) {
    using Fn = void (*)(void *, const Vec2f *);
    reinterpret_cast<Fn>(obj_vtable(node)[0x98 / 8])(node, &pos);
}

inline void widget_set_touch_enabled(void *w, bool on) {
    using Fn = void (*)(void *, int);
    reinterpret_cast<Fn>(obj_vtable(w)[0x488 / 8])(w, on ? 1 : 0);
}

inline void node_add_child(void *parent, void *child) {
    using Fn = void (*)(void *, void *);
    reinterpret_cast<Fn>(obj_vtable(parent)[0x1e8 / 8])(parent, child);
}

std::string read_libcpp_string(const void *ptr) {
    if (ptr == nullptr) return {};
    const auto *b = static_cast<const uint8_t *>(ptr);
    if ((b[0] & 1u) == 0u) {
        const size_t len = static_cast<size_t>(b[0] >> 1);
        if (len > 22) return {};
        return std::string(reinterpret_cast<const char *>(b + 1), len);
    } else {
        const size_t len = *reinterpret_cast<const size_t *>(b + 8);
        const char *data = *reinterpret_cast<const char *const *>(b + 16);
        if (data == nullptr || len > 512) return {};
        return std::string(data, len);
    }
}

bool contains_non_ascii(const std::string &s) {
    for (unsigned char c : s) {
        if (c >= 0x80) return true;
    }
    return false;
}

void my_TabContent_addChild(void *self, void *child) {
    if (g_orig_tab_add_child != nullptr) {
        g_orig_tab_add_child(self, child);
    }
    if (self == nullptr || child == nullptr || g_pv_off == 0 ||
        g_pv_get_items == nullptr || g_text_toggle_create == nullptr ||
        g_vt_text_toggle == nullptr) {
        return;
    }

    // Only react to the exact addChild(pageView) call inside SettingsLayerTabContent::init
    void *pv = *reinterpret_cast<void **>(static_cast<uint8_t *>(self) + g_pv_off);
    if (pv == nullptr || child != pv) return;

    RawVec *pages = g_pv_get_items(pv);
    if (pages == nullptr || pages->begin == nullptr || pages->end <= pages->begin) {
        LOGW("TabContent addChild(pv): pages empty");
        return;
    }

    // Identify Visual tab (language-independent): contains Story Text Speed (5-option TextToggle)
    bool is_visual = false;
    std::string localized_off;
    std::string localized_on;
    void *last_widget = nullptr;
    int total_widgets = 0;
    int total_toggles = 0;

    for (void **pit = pages->begin; pit < pages->end; ++pit) {
        void *page = *pit;
        if (page == nullptr) continue;
        RawVec *children = node_get_children(page);
        if (children == nullptr || children->begin == nullptr) continue;
        for (void **cit = children->begin; cit < children->end; ++cit) {
            void *w = *cit;
            if (w == nullptr) continue;
            total_widgets++;
            last_widget = w;
            if (*reinterpret_cast<void **>(w) == g_vt_text_toggle) {
                total_toggles++;
                const auto *opt_begin = *reinterpret_cast<const uint8_t *const *>(
                        static_cast<const uint8_t *>(w) + 0x598);
                const auto *opt_end = *reinterpret_cast<const uint8_t *const *>(
                        static_cast<const uint8_t *>(w) + 0x5a0);
                if (opt_begin != nullptr && opt_end > opt_begin) {
                    const size_t n_opts = static_cast<size_t>(opt_end - opt_begin) / 24;
                    if (n_opts == 5) {
                        is_visual = true;
                    } else if (n_opts == 2 && localized_off.empty()) {
                        localized_off = read_libcpp_string(opt_begin);
                        localized_on = read_libcpp_string(opt_begin + 24);
                    }
                }
            }
        }
    }

    LOGI("TabContent addChild(pv): pages=%td widgets=%d toggles=%d is_visual=%d",
         pages->end - pages->begin, total_widgets, total_toggles, is_visual ? 1 : 0);

    if (!is_visual) return;

    const bool use_cjk = contains_non_ascii(localized_off) || contains_non_ascii(localized_on);
    std::string title = use_cjk ? "ArcSkin 主题" : "ArcSkin Theme";
    std::string desc = use_cjk
                       ? "游戏内直接切换皮肤主题（实时热换肤）"
                       : "Switch Skin Theme In-Game (Live Hot-Swap)";
    std::string sub;
    std::vector<std::string> opts;
    opts.push_back(!localized_off.empty() ? localized_off : (use_cjk ? "关闭" : "Disabled"));

    {
        std::lock_guard<std::mutex> lk(g_cfg_mu);
        g_menu_presets.clear();
        g_menu_presets.push_back(ThemePreset{
                "minimal",
                use_cjk ? "简约" : "Minimal",
                "minimal", "minimal", "minimal", "minimal", true
        });
        g_menu_presets.push_back(ThemePreset{
                "official_dark",
                use_cjk ? "官方全暗" : "Official Dark",
                "official_dark", "official_dark", "official_dark", "official_dark", false
        });
        g_menu_presets.push_back(ThemePreset{
                "official_light",
                use_cjk ? "官方全亮" : "Official Light",
                "official_light", "official_light", "official_light", "official_light", false
        });
        for (const auto &up : g_user_presets) {
            g_menu_presets.push_back(up);
        }

        // If current active state is an unsaved custom mix, expose it cleanly as an option
        const bool cur_dyn = g_dynamic_bg.load(std::memory_order_relaxed);
        bool found_cur = false;
        for (const auto &p : g_menu_presets) {
            if (p.notes_src == g_notes_src && p.track_src == g_track_src &&
                p.effects_src == g_effects_src && p.bg_src == g_bg_src &&
                (p.bg_src != "minimal" || p.dynamic_bg == cur_dyn)) {
                found_cur = true;
                break;
            }
        }
        if (!found_cur) {
            g_menu_presets.push_back(ThemePreset{
                    "custom_mix",
                    use_cjk ? "自由混搭" : "Custom Mix",
                    g_notes_src, g_track_src, g_effects_src, g_bg_src, cur_dyn
            });
        }

        for (const auto &p : g_menu_presets) {
            opts.push_back(p.name);
        }
    }

    ArcStdFunc setter_fn = make_arc_func(kSetterVtable);
    ArcStdFunc getter_fn = make_arc_func(kGetterVtable);

    void *my_toggle = g_text_toggle_create(title, desc, sub, setter_fn, opts, getter_fn, 0);
    if (my_toggle == nullptr) {
        LOGW("SettingsLayerV2TextToggle::create returned null");
        return;
    }

    const float my_w = node_get_content_size(my_toggle)->x * node_get_scale_x(my_toggle);
    void *last_page = *(pages->end - 1);
    const float page_w = node_get_content_size(last_page)->x;

    float used_w = 0.0f;
    RawVec *last_children = node_get_children(last_page);
    if (last_children != nullptr && last_children->begin != nullptr) {
        for (void **cit = last_children->begin; cit < last_children->end; ++cit) {
            if (*cit != nullptr) {
                used_w += node_get_content_size(*cit)->x * node_get_scale_x(*cit);
            }
        }
    }

    void *target_page = last_page;
    if (used_w + my_w > page_w + 1.0f && g_layout_create != nullptr && g_pv_add_page != nullptr) {
        void *new_page = g_layout_create();
        if (new_page != nullptr) {
            node_set_content_size(new_page, *node_get_content_size(pv));
            node_set_anchor(new_page, *node_get_anchor(pv));
            widget_set_touch_enabled(new_page, true);
            g_pv_add_page(pv, new_page);
            target_page = new_page;
            used_w = 0.0f;
        }
    }

    node_set_position(my_toggle, Vec2f{used_w, 0.0f});
    // Transfer trailing divider flag from previous last widget to our widget
    if (last_widget != nullptr) {
        *(static_cast<uint8_t *>(last_widget) + 0x4b1) = 0;
    }
    *(static_cast<uint8_t *>(my_toggle) + 0x4b1) = 1;

    node_add_child(target_page, my_toggle);
    LOGI("Injected native ArcSkin toggle into Visual Settings tab (x=%.1f, pageW=%.1f, cjk=%d)",
         used_w, page_w, use_cjk ? 1 : 0);
}

// ------------------------------------------------------------------ Hooked AAsset API

AAsset *my_AAssetManager_open(AAssetManager *mgr, const char *filename, int mode) {
    if (filename != nullptr) {
        const std::string rel = normalize_rel_path(filename);
        if (!rel.empty()) {
            const ResolvedAsset res = resolve_replacement(mgr, rel);
            const bool eligible = is_skin_eligible(rel);

            // CRITICAL: Never fabricate existence for paths that don't actually exist in
            // Arcaea's APK (e.g. Cocos2d's bogus probe "img/bg/1080/1080/designant_clear.png").
            // Faking existence poisons FileUtils::_fullPathCache, causing Sprite::create() to
            // return nullptr and SIGSEGV if the theme is later switched to Official Dark / Vanilla!
            if ((eligible || res.kind != ResolvedKind::NONE) && !aasset_exists(mgr, rel)) {
                return ::AAssetManager_open(mgr, filename, mode);
            }

            if (eligible) {
                t_last_skin_rel = rel;
                t_last_mgr = mgr;
                t_last_open_ns = monotonic_ns();
            }

            if (res.kind == ResolvedKind::GAME_ASSET && !res.target.empty()) {
                AAsset *redirected = ::AAssetManager_open(mgr, res.target.c_str(), mode);
                if (redirected != nullptr) {
                    const long long cnt = g_replaced_count.fetch_add(1, std::memory_order_relaxed) + 1;
                    if (g_debug.load(std::memory_order_relaxed) || cnt <= 16) {
                        LOGI("Redirected [%lld] %s -> asset:%s",
                             cnt, rel.c_str(), res.target.c_str());
                    }
                    return redirected;
                }
            } else if (res.kind == ResolvedKind::DISK_FILE && !res.target.empty()) {
                auto *fake = new FakeAsset();
                if (read_entire_file(res.target, fake->data)) {
                    {
                        std::lock_guard<std::mutex> lk(g_fake_mu);
                        g_fakes.insert(fake);
                    }
                    g_active_fakes.fetch_add(1, std::memory_order_release);
                    const long long cnt = g_replaced_count.fetch_add(1, std::memory_order_relaxed) + 1;
                    if (g_debug.load(std::memory_order_relaxed) || cnt <= 16) {
                        LOGI("Replaced [%lld] %s -> %s (%zu bytes)",
                             cnt, rel.c_str(), res.target.c_str(), fake->data.size());
                    }
                    return reinterpret_cast<AAsset *>(fake);
                }
                delete fake;
            } else if (g_debug.load(std::memory_order_relaxed) &&
                       (rel.rfind("img/", 0) == 0 || rel.rfind("models/", 0) == 0 ||
                        rel.rfind("particle/", 0) == 0)) {
                LOGI("Passthrough: %s", rel.c_str());
            }
        }
    }

    return ::AAssetManager_open(mgr, filename, mode);
}

off_t my_AAsset_getLength(AAsset *asset) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            return static_cast<off_t>(reinterpret_cast<FakeAsset *>(asset)->data.size());
        }
    }
    return ::AAsset_getLength(asset);
}

off64_t my_AAsset_getLength64(AAsset *asset) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            return static_cast<off64_t>(reinterpret_cast<FakeAsset *>(asset)->data.size());
        }
    }
    return ::AAsset_getLength64(asset);
}

int my_AAsset_read(AAsset *asset, void *buf, size_t count) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            auto *fake = reinterpret_cast<FakeAsset *>(asset);
            if (buf == nullptr || count == 0 || fake->pos >= fake->data.size()) return 0;
            const size_t avail = fake->data.size() - fake->pos;
            const size_t to_copy = (count < avail) ? count : avail;
            memcpy(buf, fake->data.data() + fake->pos, to_copy);
            fake->pos += to_copy;
            return static_cast<int>(to_copy);
        }
    }
    return ::AAsset_read(asset, buf, count);
}

off_t my_AAsset_seek(AAsset *asset, off_t offset, int whence) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            auto *fake = reinterpret_cast<FakeAsset *>(asset);
            int64_t base = 0;
            if (whence == SEEK_SET) base = 0;
            else if (whence == SEEK_CUR) base = static_cast<int64_t>(fake->pos);
            else if (whence == SEEK_END) base = static_cast<int64_t>(fake->data.size());
            else return -1;
            const int64_t target = base + static_cast<int64_t>(offset);
            if (target < 0 || target > static_cast<int64_t>(fake->data.size())) return -1;
            fake->pos = static_cast<size_t>(target);
            return static_cast<off_t>(fake->pos);
        }
    }
    return ::AAsset_seek(asset, offset, whence);
}

off64_t my_AAsset_seek64(AAsset *asset, off64_t offset, int whence) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            auto *fake = reinterpret_cast<FakeAsset *>(asset);
            int64_t base = 0;
            if (whence == SEEK_SET) base = 0;
            else if (whence == SEEK_CUR) base = static_cast<int64_t>(fake->pos);
            else if (whence == SEEK_END) base = static_cast<int64_t>(fake->data.size());
            else return -1;
            const int64_t target = base + static_cast<int64_t>(offset);
            if (target < 0 || target > static_cast<int64_t>(fake->data.size())) return -1;
            fake->pos = static_cast<size_t>(target);
            return static_cast<off64_t>(fake->pos);
        }
    }
    return ::AAsset_seek64(asset, offset, whence);
}

const void *my_AAsset_getBuffer(AAsset *asset) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            return reinterpret_cast<FakeAsset *>(asset)->data.data();
        }
    }
    return ::AAsset_getBuffer(asset);
}

off_t my_AAsset_getRemainingLength(AAsset *asset) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        std::lock_guard<std::mutex> lk(g_fake_mu);
        if (is_fake_locked(asset)) {
            auto *fake = reinterpret_cast<FakeAsset *>(asset);
            return static_cast<off_t>(
                    fake->pos < fake->data.size() ? fake->data.size() - fake->pos : 0);
        }
    }
    return ::AAsset_getRemainingLength(asset);
}

void my_AAsset_close(AAsset *asset) {
    if (g_active_fakes.load(std::memory_order_acquire) > 0 && asset != nullptr) {
        FakeAsset *to_delete = nullptr;
        {
            std::lock_guard<std::mutex> lk(g_fake_mu);
            auto it = g_fakes.find(asset);
            if (it != g_fakes.end()) {
                to_delete = reinterpret_cast<FakeAsset *>(asset);
                g_fakes.erase(it);
            }
        }
        if (to_delete != nullptr) {
            g_active_fakes.fetch_sub(1, std::memory_order_release);
            delete to_delete;
            return;
        }
    }
    ::AAsset_close(asset);
}

// ------------------------------------------------------------------ Hooked GLES2 API

void my_glBindTexture(GLenum target, GLuint texture) {
    ::glBindTexture(target, texture);
    if (target == GL_TEXTURE_2D) {
        t_bound_tex = texture;
        if (!t_in_reload && g_reload_pending.load(std::memory_order_acquire)) {
            if (g_reload_pending.exchange(false, std::memory_order_acq_rel)) {
                t_in_reload = true;
                hot_swap_all_textures_on_gl_thread(texture);
                t_in_reload = false;
            }
        }
        if (!t_in_reload && texture != 0 &&
            g_use_dynamic_bg_now.load(std::memory_order_acquire)) {
            t_in_reload = true;
            maybe_render_dynamic_bg(texture);
            t_in_reload = false;
        }
    }
}

void my_glTexImage2D(GLenum target, GLint level, GLint internalformat,
                     GLsizei width, GLsizei height, GLint border,
                     GLenum format, GLenum type, const void *pixels) {
    ::glTexImage2D(target, level, internalformat, width, height, border, format, type, pixels);

    if (target == GL_TEXTURE_2D && level == 0 && t_bound_tex != 0 &&
        pixels != nullptr && width > 0 && height > 0) {
        if (!t_last_skin_rel.empty()) {
            const int64_t age_ns = monotonic_ns() - t_last_open_ns;
            if (age_ns >= 0 && age_ns < 2000000000LL) {
                TrackedTexture info;
                info.rel = t_last_skin_rel;
                info.mgr = t_last_mgr;
                info.width = width;
                info.height = height;
                info.is_bg_anim = is_bg_jpg_rel(info.rel) && width >= 512 && height >= 256;
                {
                    std::lock_guard<std::mutex> lk(g_tex_mu);
                    g_tracked_textures[t_bound_tex] = std::move(info);
                    rebuild_bg_hints_locked();
                }
                if (g_debug.load(std::memory_order_relaxed)) {
                    LOGI("Tracked GL tex=%u for %s (%dx%d)",
                         t_bound_tex, t_last_skin_rel.c_str(), width, height);
                }
            }
            t_last_skin_rel.clear();
        } else if (g_bg_anim_count.load(std::memory_order_relaxed) > 0) {
            // If Cocos2d reused a texture handle for a non-skin asset, untrack it cleanly
            std::lock_guard<std::mutex> lk(g_tex_mu);
            if (g_tracked_textures.erase(t_bound_tex) > 0) {
                rebuild_bg_hints_locked();
            }
        }
    }
}

void my_glDeleteTextures(GLsizei n, const GLuint *textures) {
    if (n > 0 && textures != nullptr) {
        std::lock_guard<std::mutex> lk(g_tex_mu);
        bool erased = false;
        for (GLsizei i = 0; i < n; ++i) {
            if (g_tracked_textures.erase(textures[i]) > 0) erased = true;
        }
        if (erased) rebuild_bg_hints_locked();
    }
    ::glDeleteTextures(n, textures);
}

// ------------------------------------------------------------------ ELF / GOT / Vtable Helpers

struct HookEntry {
    const char *symbol;
    void *replacement;
};

const HookEntry kHooks[] = {
        {"AAssetManager_open", reinterpret_cast<void *>(&my_AAssetManager_open)},
        {"AAsset_getLength", reinterpret_cast<void *>(&my_AAsset_getLength)},
        {"AAsset_getLength64", reinterpret_cast<void *>(&my_AAsset_getLength64)},
        {"AAsset_read", reinterpret_cast<void *>(&my_AAsset_read)},
        {"AAsset_seek", reinterpret_cast<void *>(&my_AAsset_seek)},
        {"AAsset_seek64", reinterpret_cast<void *>(&my_AAsset_seek64)},
        {"AAsset_getBuffer", reinterpret_cast<void *>(&my_AAsset_getBuffer)},
        {"AAsset_getRemainingLength", reinterpret_cast<void *>(&my_AAsset_getRemainingLength)},
        {"AAsset_close", reinterpret_cast<void *>(&my_AAsset_close)},
        {"glBindTexture", reinterpret_cast<void *>(&my_glBindTexture)},
        {"glTexImage2D", reinterpret_cast<void *>(&my_glTexImage2D)},
        {"glDeleteTextures", reinterpret_cast<void *>(&my_glDeleteTextures)},
};

constexpr size_t kHookCount = sizeof(kHooks) / sizeof(kHooks[0]);

bool segment_bounds(struct dl_phdr_info *info, const uint8_t *addr,
                    const uint8_t **seg_start, const uint8_t **seg_end) {
    for (int i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD) continue;
        const uint8_t *s = reinterpret_cast<const uint8_t *>(info->dlpi_addr + ph.p_vaddr);
        const uint8_t *e = s + ph.p_memsz;
        if (addr >= s && addr < e) {
            *seg_start = s;
            *seg_end = e;
            return true;
        }
    }
    return false;
}

const uint8_t *resolve_ptr(struct dl_phdr_info *info, ElfW(Addr) v) {
    if (v == 0) return nullptr;
    const uint8_t *s = nullptr, *e = nullptr;

    const uint8_t *as_abs = reinterpret_cast<const uint8_t *>(v);
    if (segment_bounds(info, as_abs, &s, &e)) return as_abs;

    const uint8_t *as_rel = reinterpret_cast<const uint8_t *>(info->dlpi_addr + v);
    if (segment_bounds(info, as_rel, &s, &e)) return as_rel;

    return nullptr;
}

bool write_data_slot(void **slot, void *new_val) {
    if (slot == nullptr) return false;
    if (*slot == new_val) return true;
    const long page_size = sysconf(_SC_PAGESIZE);
    auto *page_start = reinterpret_cast<void *>(
            reinterpret_cast<uintptr_t>(slot) & ~static_cast<uintptr_t>(page_size - 1));
    if (mprotect(page_start, static_cast<size_t>(page_size), PROT_READ | PROT_WRITE) != 0) {
        return false;
    }
    *slot = new_val;
    __builtin___clear_cache(reinterpret_cast<char *>(slot),
                            reinterpret_cast<char *>(slot) + sizeof(void *));
    return true;
}

const uint8_t *find_bytes(const uint8_t *start, size_t len, const void *needle, size_t nlen) {
    if (start == nullptr || needle == nullptr || nlen == 0 || len < nlen) return nullptr;
    const auto *res = memmem(start, len, needle, nlen);
    return static_cast<const uint8_t *>(res);
}

/**
 * Dynamically locates a C++ class's primary vtable in libcocos2dcpp.so using
 * in-memory RTTI (typeinfo name -> typeinfo -> vtable). Zero hardcoded offsets.
 */
void **find_primary_vtable(struct dl_phdr_info *info, const char *rtti_name) {
    const size_t nlen = strlen(rtti_name) + 1;  // include null terminator
    const uint8_t *name_addr = nullptr;

    // 1. Find RTTI name string across readable PT_LOAD segments (.rodata may share R+X segment)
    for (int i = 0; i < info->dlpi_phnum && name_addr == nullptr; ++i) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD || (ph.p_flags & PF_R) == 0) continue;
        const auto *s = reinterpret_cast<const uint8_t *>(info->dlpi_addr + ph.p_vaddr);
        name_addr = find_bytes(s, ph.p_filesz, rtti_name, nlen);
    }
    if (name_addr == nullptr) return nullptr;

    // 2. Find typeinfo struct where ti[1] == name_addr in data segments
    const uintptr_t target_name = reinterpret_cast<uintptr_t>(name_addr);
    uintptr_t ti_addr = 0;
    for (int i = 0; i < info->dlpi_phnum && ti_addr == 0; ++i) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD || (ph.p_flags & PF_R) == 0 || (ph.p_flags & PF_X) != 0) continue;
        const uintptr_t start = (info->dlpi_addr + ph.p_vaddr + 7) & ~static_cast<uintptr_t>(7);
        const uintptr_t end = info->dlpi_addr + ph.p_vaddr + ph.p_filesz;
        for (uintptr_t p = start + 8; p + 8 <= end; p += 8) {
            if (*reinterpret_cast<const uintptr_t *>(p) == target_name) {
                ti_addr = p - 8;
                break;
            }
        }
    }
    if (ti_addr == 0) return nullptr;

    // 3. Find primary vtable where vt[-1] == ti_addr and vt[-2] == 0 (offset-to-top)
    for (int i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD || (ph.p_flags & PF_R) == 0 || (ph.p_flags & PF_X) != 0) continue;
        const uintptr_t start = (info->dlpi_addr + ph.p_vaddr + 7) & ~static_cast<uintptr_t>(7);
        const uintptr_t end = info->dlpi_addr + ph.p_vaddr + ph.p_filesz;
        for (uintptr_t p = start + 8; p + 16 <= end; p += 8) {
            if (*reinterpret_cast<const uintptr_t *>(p) == ti_addr &&
                *reinterpret_cast<const int64_t *>(p - 8) == 0) {
                return reinterpret_cast<void **>(p + 8);
            }
        }
    }
    return nullptr;
}

uintptr_t decode_adrp_page(uintptr_t pc, uint32_t insn) {
    const int64_t immlo = (insn >> 29) & 0x3;
    const int64_t immhi = (insn >> 5) & 0x7ffff;
    int64_t imm = (immhi << 2) | immlo;
    if (imm & (1LL << 20)) imm -= (1LL << 21);
    return (pc & ~static_cast<uintptr_t>(0xfff)) + static_cast<uintptr_t>(imm << 12);
}

uintptr_t decode_bl_target(uintptr_t pc, uint32_t insn) {
    int64_t imm26 = insn & 0x03ffffff;
    if (imm26 & (1LL << 25)) imm26 -= (1LL << 26);
    return pc + static_cast<uintptr_t>(imm26 << 2);
}

/**
 * Discovers SettingsLayerTabContent + SettingsLayerV2TextToggle helpers and
 * installs the pure .data.rel.ro vtable pointer hook on addChild(Node*).
 */
void install_settings_vtable_hook(struct dl_phdr_info *info) {
    if (g_settings_hooked.load(std::memory_order_acquire)) return;

    void **vt_tab = find_primary_vtable(info, "23SettingsLayerTabContent");
    void **vt_toggle = find_primary_vtable(info, "25SettingsLayerV2TextToggle");
    if (vt_tab == nullptr || vt_toggle == nullptr) {
        LOGW("Settings hook: vtables missing (tab=%p toggle=%p)", vt_tab, vt_toggle);
        return;
    }

    // Locate executable segment (.text) and "Colorblind Mode\0" string (.rodata may share R+X segment)
    const uint32_t *text_insns = nullptr;
    uintptr_t text_start = 0;
    size_t text_count = 0;
    const uint8_t *cb_str = nullptr;

    for (int i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD || (ph.p_flags & PF_R) == 0) continue;
        const uintptr_t seg_addr = info->dlpi_addr + ph.p_vaddr;
        if ((ph.p_flags & PF_X) != 0 && text_insns == nullptr) {
            text_start = seg_addr;
            text_insns = reinterpret_cast<const uint32_t *>(seg_addr);
            text_count = ph.p_filesz / 4;
        }
        if (cb_str == nullptr) {
            cb_str = find_bytes(reinterpret_cast<const uint8_t *>(seg_addr),
                                ph.p_filesz, "Colorblind Mode", 16);
        }
    }
    if (text_insns == nullptr || cb_str == nullptr) {
        LOGW("Settings hook: text=%p cb_str=%p", text_insns, cb_str);
        return;
    }

    // 1. Locate SettingsLayerTabContent::init from SettingsLayerTabContent::create
    const uintptr_t vt_tab_va = reinterpret_cast<uintptr_t>(vt_tab);
    const uintptr_t vt_page = vt_tab_va & ~static_cast<uintptr_t>(0xfff);
    const uint32_t vt_off = static_cast<uint32_t>(vt_tab_va & 0xfff);

    uintptr_t tab_init_va = 0;
    for (size_t idx = 20; idx + 45 < text_count; ++idx) {
        const uint32_t insn = text_insns[idx];
        if ((insn & 0x9f000000u) != 0x90000000u) continue;
        const uintptr_t pc = text_start + idx * 4;
        if (decode_adrp_page(pc, insn) != vt_page) continue;
        const uint32_t rd = insn & 0x1fu;
        bool matched_add = false;
        for (size_t k = 1; k <= 6; ++k) {
            const uint32_t ni = text_insns[idx + k];
            if ((ni & 0xffc00000u) == 0x91000000u &&
                ((ni >> 5) & 0x1fu) == rd && ((ni >> 10) & 0xfffu) == vt_off) {
                matched_add = true;
                break;
            }
        }
        if (!matched_add) continue;

        bool has_alloc = false;
        for (size_t b = 1; b <= 20; ++b) {
            const uint32_t bi = text_insns[idx - b];
            if ((bi & 0xffe0001fu) == 0x52800000u) {
                const uint32_t imm16 = (bi >> 5) & 0xffffu;
                if (imm16 >= 0x600 && imm16 <= 0xa00) {
                    has_alloc = true;
                    break;
                }
            }
        }
        if (!has_alloc) continue;

        for (size_t f = 10; f < 45; ++f) {
            if (text_insns[idx + f] == 0x910003e1u &&
                text_insns[idx + f + 1] == 0xaa1303e0u &&
                (text_insns[idx + f + 2] & 0xfc000000u) == 0x94000000u) {
                tab_init_va = decode_bl_target(text_start + (idx + f + 2) * 4,
                                               text_insns[idx + f + 2]);
                break;
            }
        }
        if (tab_init_va != 0) break;
    }
    if (tab_init_va < text_start || tab_init_va >= text_start + text_count * 4) {
        LOGW("Settings hook: tab_init not found (vt_tab=%p)", vt_tab);
        return;
    }

    // 2. Inside SettingsLayerTabContent::init, find pv_off, PageView::getItems, addPage, Layout::create
    const size_t init_idx = (tab_init_va - text_start) / 4;
    size_t pv_off = 0;
    uintptr_t pv_get_items_va = 0;
    uintptr_t pv_add_page_va = 0;
    uintptr_t layout_create_va = 0;

    for (size_t k = 0; k < 600 && init_idx + k + 4 < text_count; ++k) {
        const uint32_t i0 = text_insns[init_idx + k];
        if ((i0 & 0xffc003ffu) == 0xf9400260u) {
            const size_t imm = static_cast<size_t>((i0 >> 10) & 0xfffu) * 8;
            if (imm >= 0x700 && imm <= 0x7a0 &&
                (text_insns[init_idx + k + 1] & 0xfc000000u) == 0x94000000u &&
                (text_insns[init_idx + k + 2] & 0xffc003ffu) == 0x910003e8u &&
                text_insns[init_idx + k + 3] == 0xeb00011fu) {
                pv_off = imm;
                pv_get_items_va = decode_bl_target(tab_init_va + (k + 1) * 4,
                                                   text_insns[init_idx + k + 1]);
                break;
            }
        }
    }
    if (pv_off == 0 || pv_get_items_va == 0) {
        LOGW("Settings hook: pv_off=0x%zx pv_get_items=%p", pv_off, reinterpret_cast<void *>(pv_get_items_va));
        return;
    }

    for (size_t k = 35; k < 600 && init_idx + k + 3 < text_count; ++k) {
        const uint32_t i0 = text_insns[init_idx + k];
        if ((i0 & 0xffc003ffu) == 0xf9400260u &&
            static_cast<size_t>((i0 >> 10) & 0xfffu) * 8 == pv_off &&
            text_insns[init_idx + k + 1] == 0xaa1503e1u &&
            (text_insns[init_idx + k + 2] & 0xfc000000u) == 0x94000000u) {
            pv_add_page_va = decode_bl_target(tab_init_va + (k + 2) * 4,
                                              text_insns[init_idx + k + 2]);
            for (size_t b = 10; b < 35; ++b) {
                const uint32_t bi = text_insns[init_idx + k - b];
                if ((bi & 0xfc000000u) == 0x94000000u &&
                    text_insns[init_idx + k - b + 2] == 0xaa0003f5u) {
                    layout_create_va = decode_bl_target(tab_init_va + (k - b) * 4, bi);
                    break;
                }
            }
            break;
        }
    }

    // 3. Locate SettingsLayerV2TextToggle::create right after "Colorblind Mode" + `mov w6, wzr; bl`
    const uintptr_t cb_va = reinterpret_cast<uintptr_t>(cb_str);
    const uintptr_t cb_page = cb_va & ~static_cast<uintptr_t>(0xfff);
    const uint32_t cb_off = static_cast<uint32_t>(cb_va & 0xfff);
    uintptr_t toggle_create_va = 0;

    for (size_t idx = 0; idx + 90 < text_count; ++idx) {
        const uint32_t insn = text_insns[idx];
        if ((insn & 0x9f000000u) != 0x90000000u) continue;
        const uintptr_t pc = text_start + idx * 4;
        if (decode_adrp_page(pc, insn) != cb_page) continue;
        const uint32_t rd = insn & 0x1fu;
        const uint32_t ni = text_insns[idx + 1];
        if ((ni & 0xffc00000u) != 0x91000000u ||
            ((ni >> 5) & 0x1fu) != rd || ((ni >> 10) & 0xfffu) != cb_off) {
            continue;
        }
        for (size_t f = 1; f < 90; ++f) {
            if (text_insns[idx + f] == 0x2a1f03e6u &&
                (text_insns[idx + f + 1] & 0xfc000000u) == 0x94000000u) {
                toggle_create_va = decode_bl_target(text_start + (idx + f + 1) * 4,
                                                    text_insns[idx + f + 1]);
                break;
            }
        }
        if (toggle_create_va != 0) break;
    }
    if (toggle_create_va == 0) {
        LOGW("Settings hook: toggle_create not found");
        return;
    }

    // 4. Pure .data.rel.ro vtable pointer swap on SettingsLayerTabContent::addChild (slot 61)
    void **add_child_slot = &vt_tab[0x1e8 / 8];
    void *orig = *add_child_slot;
    if (orig == nullptr || orig == reinterpret_cast<void *>(&my_TabContent_addChild)) return;

    g_vt_tab_content = vt_tab;
    g_vt_text_toggle = vt_toggle;
    g_pv_off = pv_off;
    g_orig_tab_add_child = reinterpret_cast<AddChildFn>(orig);
    g_pv_get_items = reinterpret_cast<GetItemsFn>(pv_get_items_va);
    g_pv_add_page = reinterpret_cast<AddPageFn>(pv_add_page_va);
    g_layout_create = reinterpret_cast<LayoutCreateFn>(layout_create_va);
    g_text_toggle_create = reinterpret_cast<TextToggleCreateFn>(toggle_create_va);

    if (write_data_slot(add_child_slot, reinterpret_cast<void *>(&my_TabContent_addChild))) {
        g_settings_hooked.store(true, std::memory_order_release);
        LOGI("Hooked SettingsLayerTabContent vtable (pv_off=0x%zx, toggleCreate=%p)",
             pv_off, reinterpret_cast<void *>(toggle_create_va));
    } else {
        LOGW("Settings hook: write_data_slot failed for add_child_slot=%p", add_child_slot);
    }
}

// ------------------------------------------------------------------ GOT/PLT Patcher

struct PatchSummary {
    int newly_patched = 0;
    int active_slots = 0;
};

int patch_libcocos_cb(struct dl_phdr_info *info, size_t, void *data) {
    auto *summary = static_cast<PatchSummary *>(data);
    if (info == nullptr || info->dlpi_name == nullptr) return 0;

    const char *base = strrchr(info->dlpi_name, '/');
    base = base ? base + 1 : info->dlpi_name;
    if (strcmp(base, "libcocos2dcpp.so") != 0) return 0;

    const ElfW(Addr) load_bias = info->dlpi_addr;

    for (int i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_DYNAMIC) continue;

        auto *dyn = reinterpret_cast<ElfW(Dyn) *>(load_bias + ph.p_vaddr);
        ElfW(Sym) *symtab = nullptr;
        const char *strtab = nullptr;
        const uint8_t *jmprel = nullptr;
        size_t jmprel_sz = 0;
        ElfW(Rela) *rela = nullptr;
        size_t rela_sz = 0;
        size_t strtab_size = 0;
        size_t pltrel_kind = 0;

        for (ElfW(Dyn) *d = dyn; d->d_tag != DT_NULL; ++d) {
            switch (d->d_tag) {
                case DT_SYMTAB:
                    symtab = reinterpret_cast<ElfW(Sym) *>(
                            const_cast<uint8_t *>(resolve_ptr(info, d->d_un.d_ptr)));
                    break;
                case DT_STRTAB:
                    strtab = reinterpret_cast<const char *>(resolve_ptr(info, d->d_un.d_ptr));
                    break;
                case DT_STRSZ:
                    strtab_size = d->d_un.d_val;
                    break;
                case DT_JMPREL:
                    jmprel = resolve_ptr(info, d->d_un.d_ptr);
                    break;
                case DT_PLTRELSZ:
                    jmprel_sz = d->d_un.d_val;
                    break;
                case DT_PLTREL:
                    pltrel_kind = d->d_un.d_val;
                    break;
                case DT_RELA:
                    rela = reinterpret_cast<ElfW(Rela) *>(
                            const_cast<uint8_t *>(resolve_ptr(info, d->d_un.d_ptr)));
                    break;
                case DT_RELASZ:
                    rela_sz = d->d_un.d_val;
                    break;
                default:
                    break;
            }
        }

        if (symtab == nullptr || strtab == nullptr) continue;
        if (jmprel != nullptr && pltrel_kind != DT_RELA) continue;

        const uint8_t *seg_s = nullptr, *seg_e = nullptr;
        if (!segment_bounds(info, reinterpret_cast<const uint8_t *>(symtab), &seg_s, &seg_e)) {
            continue;
        }
        const size_t sym_cap = static_cast<size_t>(
                seg_e - reinterpret_cast<const uint8_t *>(symtab)) / sizeof(ElfW(Sym));

        if (!segment_bounds(info, reinterpret_cast<const uint8_t *>(strtab), &seg_s, &seg_e)) {
            continue;
        }
        size_t str_cap = static_cast<size_t>(seg_e - reinterpret_cast<const uint8_t *>(strtab));
        if (strtab_size != 0 && strtab_size < str_cap) str_cap = strtab_size;
        if (sym_cap == 0 || str_cap == 0) continue;

        auto handle_rel = [&](uint64_t r_offset, uint64_t r_info) {
            const uint32_t type = static_cast<uint32_t>(ELF64_R_TYPE(r_info));
            if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) return;
            const uint64_t sym_idx = ELF64_R_SYM(r_info);
            if (sym_idx == 0 || sym_idx >= sym_cap) return;
            const uint32_t st_name = symtab[sym_idx].st_name;
            if (st_name >= str_cap) return;

            const char *sym = strtab + st_name;
            const size_t remain = str_cap - st_name;
            const size_t len = strnlen(sym, remain);

            for (size_t k = 0; k < kHookCount; ++k) {
                const size_t want_len = strlen(kHooks[k].symbol);
                if (len != want_len || memcmp(sym, kHooks[k].symbol, want_len) != 0) continue;

                void **slot = reinterpret_cast<void **>(load_bias + r_offset);
                if (*slot == kHooks[k].replacement) {
                    summary->active_slots++;
                    return;
                }
                if (write_data_slot(slot, kHooks[k].replacement)) {
                    summary->newly_patched++;
                    summary->active_slots++;
                }
                return;
            }
        };

        if (jmprel != nullptr) {
            const auto *plt = reinterpret_cast<const ElfW(Rela) *>(jmprel);
            for (size_t n = 0; n < jmprel_sz / sizeof(ElfW(Rela)); ++n) {
                handle_rel(static_cast<uint64_t>(plt[n].r_offset),
                           static_cast<uint64_t>(plt[n].r_info));
            }
        }
        for (size_t n = 0; n < rela_sz / sizeof(ElfW(Rela)); ++n) {
            handle_rel(static_cast<uint64_t>(rela[n].r_offset),
                       static_cast<uint64_t>(rela[n].r_info));
        }
    }

    // Also install the native Visual Settings vtable hook once libcocos2dcpp.so is mapped
    install_settings_vtable_hook(info);
    return 0;
}

std::mutex g_patch_mu;

bool patch_now() {
    std::lock_guard<std::mutex> lk(g_patch_mu);
    PatchSummary sum;
    dl_iterate_phdr(patch_libcocos_cb, &sum);
    if (sum.newly_patched > 0) {
        LOGI("Patched %d GOT slot(s) in libcocos2dcpp.so (total active=%d)",
             sum.newly_patched, sum.active_slots);
    }
    if (sum.active_slots >= 4) {
        g_hooked.store(true, std::memory_order_release);
        return true;
    }
    return false;
}

void start_watcher() {
    if (g_watcher_started.exchange(true)) return;
    std::thread([]() {
        for (int i = 0; i < 200; ++i) {
            if (patch_now()) break;
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
        }
        while (true) {
            std::this_thread::sleep_for(std::chrono::milliseconds(2000));
            patch_now();
        }
    }).detach();
}

}  // namespace

// ------------------------------------------------------------------ JNI Bridge

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

static std::string jstr_to_std(JNIEnv *env, jstring js) {
    if (js == nullptr) return {};
    const char *c = env->GetStringUTFChars(js, nullptr);
    if (c == nullptr) return {};
    std::string out(c);
    env->ReleaseStringUTFChars(js, c);
    return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_arcskin_NativeBridge_installNative(JNIEnv *env, jclass clazz) {
    if (g_bridge_cls == nullptr) {
        g_bridge_cls = static_cast<jclass>(env->NewGlobalRef(clazz));
        g_decode_mid = env->GetStaticMethodID(
                g_bridge_cls, "decodeImageToRgba", "([BII)[B");
        g_on_theme_changed_mid = env->GetStaticMethodID(
                g_bridge_cls, "onInGameThemeChanged",
                "(ZLjava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Z)V");
    }
    const bool ok = patch_now();
    start_watcher();
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_arcskin_NativeBridge_setUserPresetsNative(JNIEnv *env, jclass, jstring presetsText) {
    const std::string raw = jstr_to_std(env, presetsText);
    std::vector<ThemePreset> parsed;
    size_t pos = 0;
    while (pos < raw.size()) {
        size_t nl = raw.find('\n', pos);
        if (nl == std::string::npos) nl = raw.size();
        std::string line = raw.substr(pos, nl - pos);
        pos = nl + 1;
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty()) continue;

        std::vector<std::string> cols;
        size_t cpos = 0;
        while (cpos <= line.size()) {
            size_t tab = line.find('\t', cpos);
            if (tab == std::string::npos) {
                cols.push_back(line.substr(cpos));
                break;
            }
            cols.push_back(line.substr(cpos, tab - cpos));
            cpos = tab + 1;
        }
        if (cols.size() >= 7 && !cols[0].empty() && !cols[1].empty()) {
            ThemePreset tp;
            tp.id = cols[0];
            tp.name = cols[1];
            tp.notes_src = cols[2];
            tp.track_src = cols[3];
            tp.effects_src = cols[4];
            tp.bg_src = cols[5];
            tp.dynamic_bg = (cols[6] == "1" || cols[6] == "true");
            parsed.push_back(std::move(tp));
        }
    }
    {
        std::lock_guard<std::mutex> lk(g_cfg_mu);
        g_user_presets = std::move(parsed);
    }
    LOGI("Loaded %zu user theme preset(s) for in-game Visual Settings switcher", g_user_presets.size());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_arcskin_NativeBridge_patchNowNative(JNIEnv *, jclass) {
    return patch_now() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_arcskin_NativeBridge_configureNative(
        JNIEnv *env, jclass,
        jstring packRoot, jstring customRoot, jstring themesRoot,
        jboolean enabled, jstring notesSrc, jstring trackSrc,
        jstring effectsSrc, jstring bgSrc, jboolean dynamicBg,
        jboolean debug, jlong syncRev) {
    const std::string pr = jstr_to_std(env, packRoot);
    const std::string cr = jstr_to_std(env, customRoot);
    const std::string tr = jstr_to_std(env, themesRoot);
    const std::string ns = jstr_to_std(env, notesSrc);
    const std::string ts = jstr_to_std(env, trackSrc);
    const std::string es = jstr_to_std(env, effectsSrc);
    const std::string bs = jstr_to_std(env, bgSrc);

    const bool b_en = (enabled == JNI_TRUE);
    const bool b_dyn = (dynamicBg == JNI_TRUE);
    const bool b_dbg = (debug == JNI_TRUE);
    const int64_t rev = static_cast<int64_t>(syncRev);

    bool changed = false;
    {
        std::lock_guard<std::mutex> lk(g_cfg_mu);
        if (!pr.empty()) g_pack_root = pr;
        if (!cr.empty()) g_custom_root = cr;
        if (!tr.empty()) g_themes_root = tr;

        if (!ns.empty() && g_notes_src != ns) { g_notes_src = ns; changed = true; }
        if (!ts.empty() && g_track_src != ts) { g_track_src = ts; changed = true; }
        if (!es.empty() && g_effects_src != es) { g_effects_src = es; changed = true; }
        if (!bs.empty() && g_bg_src != bs) { g_bg_src = bs; changed = true; }

        if (g_enabled.exchange(b_en, std::memory_order_relaxed) != b_en) changed = true;
        if (g_dynamic_bg.exchange(b_dyn, std::memory_order_relaxed) != b_dyn) changed = true;
        if (rev > 0 && g_sync_rev.exchange(rev, std::memory_order_relaxed) != rev) changed = true;

        refresh_dynamic_bg_flag_locked();
    }

    g_debug.store(b_dbg, std::memory_order_relaxed);

    if (changed) {
        g_reload_pending.store(true, std::memory_order_release);
    }

    LOGI("Config updated: enabled=%d notes=%s track=%s effects=%s bg=%s dynBg=%d debug=%d changed=%d",
         b_en ? 1 : 0, ns.c_str(), ts.c_str(), es.c_str(), bs.c_str(),
         b_dyn ? 1 : 0, b_dbg ? 1 : 0, changed ? 1 : 0);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_arcskin_NativeBridge_triggerHotSwapNative(JNIEnv *, jclass) {
    g_reload_pending.store(true, std::memory_order_release);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_arcskin_NativeBridge_isHookedNative(JNIEnv *, jclass) {
    return g_hooked.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_arcskin_NativeBridge_replacedCountNative(JNIEnv *, jclass) {
    return static_cast<jlong>(g_replaced_count.load(std::memory_order_relaxed));
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_arcskin_NativeBridge_hotSwapCountNative(JNIEnv *, jclass) {
    return static_cast<jlong>(g_hotswap_count.load(std::memory_order_relaxed));
}
