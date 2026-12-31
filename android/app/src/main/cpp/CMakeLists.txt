cmake_minimum_required(VERSION 3.22)
project(minecraftvr C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_compile_options(-Wall -Wextra -fvisibility=hidden -fvisibility-inlines-hidden)

# Loaded into the game, before the system's libraries. In a patched game it takes the place of libGLESv2.so, whose other functions
# are found through it, so it must name that library although it does not call it.
add_library(mcvr SHARED hook.cpp input_game.cpp platform_android.cpp)
target_link_libraries(mcvr -Wl,--no-as-needed GLESv2 EGL android log dl)
target_link_options(mcvr PRIVATE -Wl,-z,defs -Wl,-Bsymbolic -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map)
set_target_properties(mcvr PROPERTIES OUTPUT_NAME GLESvr LINK_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/exports.map)

# In the place of the other two, in a patched game. The names are as long as the real ones: see Patch.kt.
foreach(pair "EGv:EGL" "androiv:android")
    string(REPLACE ":" ";" names ${pair})
    list(GET names 0 ours)
    list(GET names 1 real)
    add_library(${ours} SHARED stub.c)
    target_link_libraries(${ours} -Wl,--no-as-needed mcvr ${real})
endforeach()

# Loaded into the helper.
add_library(mcvrinput SHARED input_jni.cpp)
