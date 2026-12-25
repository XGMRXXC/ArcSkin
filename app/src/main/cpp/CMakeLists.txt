cmake_minimum_required(VERSION 3.22.1)
project(arcskin_native CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(arcskin_native SHARED
        arcskin_native.cpp)

find_library(log-lib log)
find_library(android-lib android)
find_library(gles2-lib GLESv2)
find_library(egl-lib EGL)
target_link_libraries(arcskin_native ${log-lib} ${android-lib} ${gles2-lib} ${egl-lib})
