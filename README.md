# ArcSkin

**ArcSkin** 是一款面向 Arcaea（`moe.low.arc`）的 **LSPosed / LSPatch（支持 Root 与免 Root 双模式）纯外观换肤与主题管理模块**。  
模块同时提供 **libxposed API 102** 与 **传统 Xposed API 82/93** 双入口，采用零代码段补丁的纯数据指针重定向架构（GOT/PLT 贴图流重定向 + `.data.rel.ro` 虚表开关接入 + OpenGL ES 2 实时热换肤与 GPU FBO 动态背景着色器）以及**免 Root `ContentProvider` 主题包同步通道**，支持**游戏内原生「设置 → 视觉」直接切换主题、多槽位自由混搭、以及自定义主题包（`.arcskin` / `.zip`）导入导出**。

> **免责声明**：本模块仅对本地贴图资源做视觉外观重定向与界面选项注入，不修改任何游戏逻辑、分数、判定或数值。请仅在本地离线练习环境使用，切勿用于任何违规用途。

---

## 核心特性

### 1. 三大内置主题（开箱即用）
- **简约（默认）**：极简深蓝发光风格——冰白发光地面 Tap、冰蓝流光 Hold、浅蓝晶体天键 Arctap、深蓝半透明轨道、发光 Sky Input 横线与标签、紧凑高对比纯白青光扩散环打击特效、以及 **GPU 实时渲染的动态深空星空背景**（极光丝带、体积光束、视差星尘与偶发流星，适配 4:3 平板满屏无黑边）。
- **官方全暗（Conflict 侧）**：直接无损重定向到游戏自带的官方 Conflict 暗侧资源，零额外体积；所有浅色音符、轨道、打击特效与浅色曲绘背景自动切换为对应曲包的 Conflict 暗侧版本（纯浅色曲包自动回退官方 `base_conflict.jpg`）。
- **官方全亮（Light 侧）**：直接无损重定向到游戏自带的官方 Light 亮侧资源；所有暗侧音符、暗侧轨道、打击特效与暗侧曲绘背景自动切换为对应曲包的 Light 亮侧版本（纯暗侧曲包自动回退官方 `base_light.jpg`）。

### 2. 游戏内直接切换主题 & 实时热换肤
- 无需反复切回模块 App：打开 Arcaea **「设置 → 视觉」**，翻到最后一页（「帧率」右侧），即可看到原生融入的 **「ArcSkin 主题」** 选项。
- 点击即可在 **`关闭` / `简约` / `官方全暗` / `官方全亮` / 所有已保存及导入主题** 之间循环切换。
- 基于 OpenGL ES 2 纹理追踪与原地重传机制，切换主题后**无需重启游戏即可即时热换肤**，并自动持久化当前选择。

### 3. 四槽位自由混搭 + Miuix-Glass 平板/手机自适应 UI
- 支持按 **音符 (`notes`) · 轨道与判定线 (`track`) · 蛇与打击特效 (`effects`) · 游戏背景 (`bg`)** 四个槽位独立混搭任意内置或导入主题。
- 基于 **Miuix 0.9.5 (`miuix-glass`)** 构建，支持 HyperOS 4 液态玻璃质感、Pad 横屏双栏布局 + 左侧可收起液态玻璃导航栏（`GlassNavigationRail`）、左右滑动切页动画（`HorizontalPager`）以及手机端底部悬浮胶囊导航栏（`GlassNavigationBar`）。

---

## 安装与基础使用

ArcSkin v2.4.0+ 同时兼容 **Root (LSPosed)** 与 **免 Root (LSPatch)** 两种运行环境，设备需为 `arm64-v8a`（Android 8.0+）。

### 方式一：Root 环境（LSPosed，推荐）
1. 从 [Releases](https://github.com/XGMRXXC/ArcSkin/releases) 下载最新 `ArcSkin-v*.apk` 并安装。
2. 在 LSPosed 管理器中启用 **ArcSkin**（同时支持现代 API 102 与旧版 API 82/93 框架），勾选作用域 **`Arcaea`（`moe.low.arc`）**。
3. 打开 **ArcSkin** App 一次（无需额外授予 App Root 权限，内置免 Root `ContentProvider` + 广播即可完成同步；若存在 Root 也会自动启用双通道兜底）。
4. **彻底重启 Arcaea**，即可生效；后续可直接在游戏内 **设置 → 视觉 →「ArcSkin 主题」** 一键切换。

### 方式二：免 Root 环境（LSPatch 详细使用教程）

> **免 Root / LSPatch 重要提示**
> 1. LSPatch 的原理是对目标游戏 APK 重新打包并重新签名，因此**安装修补包前需要卸载原版 Arcaea**（卸载会清除本地未云同步的数据，请务必提前备份！）。
> 2. 不同版本 Arcaea 可能存在额外的签名或完整性校验，且重签名客户端登录官方联机账号的风控风险高于 Root + LSPosed。**强烈建议免 Root 用户仅用于本地离线练习与测试，使用风险自负。**

#### 1. 准备工作
1. 设备需为 **Android 8.0+ / `arm64-v8a`**。
2. 下载并安装 **LSPatch 管理器**（推荐使用维护较新的分支，如 JingMatrix LSPatch 等支持 Android 13–16+ 的版本）以及最新 [Releases](https://github.com/XGMRXXC/ArcSkin/releases) 中的 **`ArcSkin-v2.4.0+.apk`**。
3. （可选但推荐）若计划使用「本地模式」，需同时安装并启动 **Shizuku**（无线调试即可免 Root 激活，LSPatch 管理器通过 Shizuku 读取模块与管理作用域）。

#### 2. 选择修补模式（本地模式 vs 集成模式）

| 修补模式 | 优点 | 注意事项 |
| --- | --- | --- |
| **本地模式（Local Mode，强烈推荐）** | 后续升级 ArcSkin 或管理模块时**无需重新修补游戏**；与 ArcSkin App 配合导入 `.arcskin.zip` 主题包最顺滑 | 需保留 LSPatch 管理器（并开启 Shizuku 服务） |
| **集成模式（Portable / Embedded Mode）** | 修补后的游戏自带 ArcSkin，无需运行 LSPatch / Shizuku 即可使用内置 3 套主题与游戏内直切 | 升级 ArcSkin 需重新修补游戏；若要导入外部 `.arcskin.zip` 皮肤包，仍需同时安装 ArcSkin App 用于同步 |

#### 3. 修补并安装 Arcaea（以本地模式为例）
1. 打开 **LSPatch**，切到底部 **「管理」** 页（首次使用需指定一个本地目录存放修补输出的 APK）。
2. 点击右下角 **`+` 号**，选择 **「从已安装的应用中选择」**（或直接选择本地 Arcaea 安装包），找到 **`Arcaea`（`moe.low.arc`）**。
3. 修补选项配置：
   - **修补模式**：选择 **「本地模式」**（如用集成模式，则选择「集成模式」并在下方 **「嵌入模块」** 中勾选 `ArcSkin`）。
   - **签名绕过（Signature Bypass）**：建议选择 **`Lv2（绕过 PM 与原生层签名校验）`**；若个别机型出现异常，可改试 `Lv1`。
   - 其余选项保持默认即可，点击 **「开始修补」** 并等待完成（Arcaea 体积较大，通常需要 30 秒 – 2 分钟）。
4. 修补完成后点击 **「安装」**：
   - 若提示「签名不一致无法覆盖安装」，请先**确认已备份数据**，手动卸载原版 Arcaea 后再点击安装修补版。

#### 4. 关联 ArcSkin 模块并启用
- **本地模式**：在 LSPatch **「管理」→「应用」** 中点开已安装的 `Arcaea`，点击 **「模块作用域」**，勾选 **`ArcSkin`** 并保存。
- **集成模式**：修补时已将 ArcSkin 嵌入，无需额外勾选，直接进入下一步即可。

#### 5. 同步自定义皮肤包与游戏内热换肤（免 Root 关键技巧）
1. 先打开一次 **ArcSkin App**，选择喜欢的主题，或点击 **「导入主题包」** 导入 `.arcskin.zip`（App 会自动将配置与主题包准备到免 Root `ContentProvider` 通道，无需任何 Root 权限）。
2. 启动修补后的 **Arcaea**，进入 **「设置 → 视觉」** 翻到最后一页（「帧率」右侧），看到 **`ArcSkin 主题`** 即表示注入成功！直接点击即可在 **关闭 / 简约 / 官方全暗 / 官方全亮 / 自定义主题** 之间零重启热换肤。
3. **Android 11+ 免 Root 同步小技巧**：如果导入了新的 `.arcskin.zip` 皮肤包后，冷启动游戏发现游戏内「ArcSkin 主题」菜单里还没出现新主题（部分系统会因包可见性限制冷启动直连 `ContentProvider`），只需：
   - **保持 Arcaea 在后台运行**（不要杀掉进程）；
   - 切到 **ArcSkin App**，点击 **「设置 → 立即重新同步主题库到游戏」**（或直接点选刚导入的主题）；
   - ArcSkin 会通过带 `FLAG_GRANT_READ_URI_PERMISSION` 的实时广播穿透包可见性限制，直接把主题包流式解压进游戏私有目录，随后永久保留在游戏内菜单中！

#### 6. LSPatch 常见问题排查
- **修补后打开游戏闪退**：优先尝试在 LSPatch 中切换签名绕过等级（`Lv2` ↔ `Lv1`），并确认设备为 `arm64-v8a`；若使用集成模式，请确认下载的是 **`ArcSkin v2.4.0` 及以上版本**（旧版仅支持 API 102，不兼容经典 LSPatch）。
- **游戏内「设置 → 视觉」看不到「ArcSkin 主题」**：
  1. 确认在视觉设置里**向右翻到了最后一页**（「帧率」开关右侧）；
  2. 本地模式请确认 LSPatch 管理器中已为 Arcaea 勾选 ArcSkin，且 Shizuku 服务正常运行；
  3. 可在电脑通过 `adb logcat -s ArcSkin ArcSkinNative` 查看注入日志排查。
- **之后更新了 ArcSkin 版本怎么操作**：
  - 本地模式：直接覆盖安装新版 `ArcSkin.apk`，彻底重启 Arcaea 即可；
  - 集成模式：安装新版 `ArcSkin.apk` 后，用 LSPatch 重新修补一次 Arcaea 并覆盖安装（因签名同为 LSPatch 签名，无需卸载重装）。

---

## 主题包完全指南（制作、导入、导出与混搭）

ArcSkin 支持标准化的 **`.arcskin` / `.zip` 主题包**，可用于备份自己的混搭方案、分享自制皮肤，或导入第三方贴图包。

### 一、如何使用主题包

#### 1. 导入主题包
1. 打开 **ArcSkin** App，点击首页右上角 **导入图标** 或底部的 **「导入主题包」** 按钮。
2. 在系统文件选择器中选中 `.arcskin` 或 `.zip` 压缩包（最大解压限制 64 MB）。
3. 导入成功后，该主题会自动：
   - 加入 **「主题」→「我的主题与导入包」** 列表并立即启用；
   - 其包含的自定义槽位（例如仅包含音符和背景）会自动出现在 **「混搭」** 页对应槽位的下拉选项中，方便与其他主题混搭；
   - 自动同步至游戏内 **「设置 → 视觉 → ArcSkin 主题」** 菜单，下次可直接在游戏里一键切换。

#### 2. 自由混搭与保存主题
1. 切换到 **「混搭」** 页，为 **音符外观 / 轨道与判定线 / 蛇与打击特效 / 游戏背景** 分别选择来源（如：`官方全暗音符 + 简约打击特效 + 导入背景`）。
2. 当背景槽位选择 **「简约」** 时，下方可单独开关 **「GPU 实时动态深空背景」**（关闭则使用静态 4:3 深空贴图）。
3. 点击 **「保存混搭为主题」**，输入主题名称与备注即可保存到本地主题库。

#### 3. 导出分享主题包
- 在 **「主题」** 页点击任意主题右侧的 **分享（导出）图标**，选择保存位置，即可导出为 `<主题名>.arcskin.zip`。
- 导出包会自动打包 `theme.json`（含混搭配置与元信息）、所有引用到的自定义贴图文件以及说明文档 `README.txt`，发给其他用户即可直接导入复现。

---

### 二、如何制作自己的主题包

ArcSkin 兼容 **两种压缩包目录结构**：推荐的 **标准槽位结构（带 `theme.json`）**，以及零配置的 **原生 Arcaea 目录结构**（不写 `theme.json` 也能自动识别分类）。

#### 方式 A：标准槽位结构（推荐）

将以下文件直接打包为 `.zip`（可重命名为 `.arcskin` 或 `.arcskin.zip`）：

```text
MyTheme.arcskin.zip
├── theme.json                         # 主题元信息与各槽位配置（可选但推荐）
├── notes/                             # [槽位 1] 音符贴图
│   ├── img/
│   │   ├── note.png                   # 地面 Tap（Light 侧）
│   │   ├── note_dark.png              # 地面 Tap（Conflict 侧）
│   │   ├── note_hold.png              # 长条 Hold（Light 未按）
│   │   ├── note_hold_hi.png           # 长条 Hold（Light 按住高亮）
│   │   ├── note_hold_dark.png         # 长条 Hold（Conflict 未按）
│   │   └── note_hold_dark_hi.png      # 长条 Hold（Conflict 按住高亮）
│   └── models/
│       ├── tap_l.png                  # 3D 天键 Arctap（Light 侧）
│       ├── tap_d.png                  # 3D 天键 Arctap（Conflict 侧）
│       ├── sfx_l_core.jpg             # SFX 天键核心贴图（Light，可选）
│       ├── sfx_l_note.jpg             # SFX 天键外壳贴图（Light，可选）
│       ├── sfx_d_core.jpg             # SFX 天键核心贴图（Conflict，可选）
│       └── sfx_d_note.jpg             # SFX 天键外壳贴图（Conflict，可选）
├── track/                             # [槽位 2] 轨道、判定线与 Sky Input
│   └── img/
│       ├── track.png                  # 主轨道（Light 侧）
│       ├── track_dark.png             # 主轨道（Conflict 侧）
│       ├── track_black.png            # 黑色特殊轨道（可选）
│       ├── track_colorless.png        # 无色侧轨道（可选）
│       ├── track_lane_divider.png     # 轨道分隔线
│       ├── track_extralane_light.png  # 6K 扩展轨道（Light）
│       ├── track_extralane_dark.png   # 6K 扩展轨道（Conflict）
│       ├── track_critical_line.png    # 主判定线
│       ├── track_critical_extra_light.png
│       ├── track_critical_extra_dark.png
│       ├── lane_hit.png               # 按压轨道打击光柱
│       ├── air_input.png              # Sky Input 横线（低清回退）
│       ├── skylabel.png               # SKY INPUT 文字标签
│       ├── bg_glow_light.png          # 底部光晕（Light）
│       ├── bg_glow_dark.png           # 底部光晕（Conflict）
│       └── 1080/
│           ├── air_input.png          # Sky Input 高清横线
│           └── skylabel.png           # SKY INPUT 高清标签
├── effects/                           # [槽位 3] 打击特效、蛇与判定字
│   ├── img/
│   │   ├── arc_body.png               # 3D 蛇体 / 灰线基础贴图
│   │   ├── arc_body_hi.png            # 3D 蛇体按住高亮贴图
│   │   ├── ingame.png                 # 蛇体左右切面图集（1024×1）
│   │   ├── arc_cap.png                # 蛇头菱形指示器
│   │   ├── 1080/arc_cap.png           # 蛇头高清指示器
│   │   ├── height_indicator.png       # 天键垂直高度线
│   │   ├── hit_pure.png               # PURE 判定文字
│   │   ├── hit_far.png                # FAR 判定文字
│   │   ├── hit_lost.png               # LOST 判定文字
│   │   └── touch_effect.png           # 触屏点击波纹序列帧
│   └── particle/
│       ├── note_light.png             # Light 侧打击特效序列帧
│       ├── note_conflict.png          # Conflict 侧打击特效序列帧
│       ├── note_colorless.png         # 无色侧打击特效序列帧
│       ├── note_mirai_light.png       # 特殊包 Light 打击特效
│       ├── note_mirai_conflict.png    # 特殊包 Conflict 打击特效
│       ├── note_sfx.png               # SFX 天键打击特效序列帧
│       ├── challenge_white.png        # 特殊/长按光环序列帧
│       ├── particle_arc.png           # 蛇长按粒子贴图
│       ├── particle_arc.plist         # 蛇长按粒子参数配置（XML）
│       ├── particle_arc_mirai_light.plist
│       └── particle_arc_mirai_conflict.plist
└── bg/                                # [槽位 4] 游戏背景
    ├── bg_custom.jpg                  # 自定义曲绘背景（也支持 bg_custom.png）
    └── bg_clear.png                   # 自定义 Clear 遮罩（可选；不放则自动屏蔽原遮罩）
```

> **提示**：4 个槽位**全都是可选的**！如果你只想做一套「自定义背景包」或「仅替换音符 + 打击特效」，只需要放入对应的文件夹即可，其余未包含的槽位可以在 `theme.json` 中指定复用 `minimal` / `official_dark` / `official_light` / `vanilla`，或在导入后于 App「混搭」页自由组合。

#### `theme.json` 字段说明

```json
{
  "format": 1,
  "name": "我的星海主题",
  "author": "你的名字",
  "description": "自制青蓝音符 + 极简打击特效 + 4:3 星海背景",
  "notes": "custom",
  "track": "minimal",
  "effects": "custom",
  "bg": "custom",
  "dynamicBg": false
}
```

各槽位（`notes` / `track` / `effects` / `bg`）支持的值：
- `"custom"`：使用本压缩包中对应文件夹内的贴图资源。
- `"minimal"`：复用内置「简约」主题的该槽位。
- `"official_dark"`：复用内置「官方全暗」（Conflict 侧）的该槽位。
- `"official_light"`：复用内置「官方全亮」（Light 侧）的该槽位。
- `"vanilla"`：不替换，保留游戏原版资源。
- `"dynamicBg"`（布尔值）：仅在 `"bg": "minimal"` 时生效，控制是否启用 GPU 实时动态星空背景。

#### 方式 B：原生 Arcaea 路径自动识别（免写 `theme.json`）

你也可以直接把按照 Arcaea 原生路径组织的贴图打成 `.zip`（支持带一层外层文件夹或带 `assets/` 前缀）：
- `img/note*.png`、`models/*` → 自动归类到 `notes/`
- `img/track*`、`img/lane_hit.png`、`img/*air_input.png`、`img/*skylabel.png`、`img/bg_glow*` → 自动归类到 `track/`
- `particle/*`、`img/hit_*.png`、`img/arc_*`、`img/1080/arc_cap.png`、`img/height_indicator.png`、`img/ingame.png`、`img/touch_effect.png` → 自动归类到 `effects/`
- `img/bg/*` 或根目录的 `bg.jpg` / `bg.png` → 自动归类到 `bg/bg_custom.*`

---

### 三、关键贴图规格与避坑指南

为了保证游戏内比例准确且实时热换肤不拉伸，强烈建议严格按以下原生像素尺寸制作：

| 资源路径 | 推荐像素尺寸 | 格式 / 排列说明 |
| :--- | :--- | :--- |
| `img/note.png` / `note_dark.png` | `247 × 64` | RGBA PNG，单帧地面 Tap |
| `img/note_hold*.png` | `247 × 379` | RGBA PNG，垂直无缝平铺更佳 |
| `models/tap_l.png` / `tap_d.png` | `247 × 340` | RGBA PNG，3D 天键方块贴图 |
| `img/track*.png` | `1024 × 256` | RGBA PNG，两侧导轨宽约 `36px`，中间 4 轨无缝衔接 |
| `img/track_lane_divider.png` | `12 × 796` | RGBA PNG，顶部向远处渐隐 |
| `img/track_critical_line.png` | `1 × 27` | RGBA PNG，横向自动拉伸 |
| `img/lane_hit.png` | `1 × 256` | RGBA PNG，底部（`y=255`）靠判定线 |
| `img/air_input.png` / `1080/air_input.png` | `1 × 51` / `11520 × 59` | RGBA PNG，Sky Input 发光横线 |
| `img/skylabel.png` / `1080/skylabel.png` | `130 × 39` / `165 × 51` | RGBA PNG，`SKY INPUT` 标签 |
| `img/arc_body.png` / `arc_body_hi.png` | `247 × 340` | **重要：请保持全宽实心不镂空**（避免中间或边缘出现 `alpha=0` 透明带，否则 3D 蛇体与灰线会变空心） |
| `img/ingame.png` | `1024 × 1` | RGBA PNG，图集段：`0..255` 蛇左面、`257..512` 蛇右面、`514..769` Hold、`771` 灰、`773` 白 |
| `img/arc_cap.png` / `1080/arc_cap.png` | `256 × 256` / `84 × 84` | RGBA PNG，使用纯白中性色（游戏会按红/蓝蛇自动染色） |
| `img/hit_pure.png` / `hit_far.png` / `hit_lost.png` | `114 × 108` | RGBA PNG，判定文字 |
| `particle/note_light.png` / `note_conflict.png` 等 | `1024 × 1024` | **4 列 × 4 行**序列帧（每格 `256 × 256`，共 16 帧，从左到右、从上到下）；实际特效半径建议控制在单格的 `6%~22%` 以防过大糊屏 |
| `particle/note_sfx.png` | `1536 × 1280` | **6 列 × 5 行**序列帧（每格 `256 × 256`，前 29 帧有效，右下角第 30 格留空） |
| `particle/challenge_white.png` | `1080 × 1080` | **4 列 × 4 行**序列帧（每格 `270 × 270`，共 16 帧） |
| `img/touch_effect.png` | `512 × 512` | **4 列 × 4 行**序列帧（每格 `128 × 128`，前 14 帧有效，最后 2 格留空） |
| `particle/particle_arc.png` | `64 × 64` | RGBA PNG，纯白粒子素材（颜色与大小可在 `particle_arc.plist` 中调整） |
| `bg/bg_custom.jpg`（或 `.png`） | **`1920 × 1440`（4:3）** | 推荐使用 4:3 画幅，确保平板上下无黑边，16:9 手机会自动居中裁切 |

> 你可以参考仓库中的内置皮肤生成脚本 [`tools/generate_skin.py`](tools/generate_skin.py)，里面完整演示了每一张贴图的尺寸与绘制方式。

---

## 从源码构建

### 环境要求
- **JDK 17+**（推荐 JDK 21 / 25）
- **Android SDK**（`compileSdk = 37`，`NDK 28.2.13676358`，`CMake 3.22.1`）
- **Python 3 + Pillow**（用于生成内置「简约」皮肤贴图：`pip install pillow`）

### 编译命令

```powershell
# 1. 生成内置贴图资源
python tools/generate_skin.py app/src/main/assets/arcskin

# 2. 编译 Release APK
.\gradlew.bat :app:assembleRelease
```

Windows 下也可以直接运行根目录的 [`build.ps1`](build.ps1) 一键完成贴图生成、APK 编译、输出到 `dist/` 与签名校验。

---

## 开源许可

本项目采用 [MIT License](LICENSE) 开源。
