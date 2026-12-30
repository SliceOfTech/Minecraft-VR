cmake_minimum_required(VERSION 3.22)
project(minecraftvr CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_compile_options(-Wall -Wextra -fvisibility=hidden -fvisibility-inlines-hidden)

# Loaded into the game. It must not need OpenGL itself: it stands before it.
add_library(mcvr SHARED hook.cpp platform_android.cpp)
target_link_libraries(mcvr android log dl)
target_link_options(mcvr PRIVATE -Wl,-z,defs -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map)
set_target_properties(mcvr PROPERTIES LINK_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/exports.map)

# Loaded into the helper.
add_library(mcvrinput SHARED input_jni.cpp)
