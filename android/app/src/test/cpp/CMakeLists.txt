# Tests of the code that runs in the game, on a PC: cmake -S . -B build && cmake --build build && ctest --test-dir build
cmake_minimum_required(VERSION 3.22)
project(minecraftvr_tests CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_compile_options(-Wall -Wextra -Wno-cast-function-type -fvisibility=hidden)
set(MAIN ${CMAKE_CURRENT_SOURCE_DIR}/../../main/cpp)
include_directories(${MAIN})
enable_testing()

add_executable(logic_test logic_test.cpp)
add_test(NAME logic COMMAND logic_test)

# A stand-in for the game draws a known scene through the real hook, with a PC's OpenGL ES.
find_library(EGL_LIBRARY EGL)
find_library(GLES_LIBRARY GLESv2)
if(EGL_LIBRARY AND GLES_LIBRARY)
    add_library(mcvr SHARED ${MAIN}/hook.cpp platform_test.cpp)
    target_link_libraries(mcvr ${CMAKE_DL_LIBS})
    target_link_options(mcvr PRIVATE -Wl,-Bsymbolic -Wl,--version-script=${MAIN}/exports.map)
    add_library(readscreen SHARED read_screen.cpp)
    target_compile_options(readscreen PRIVATE -fvisibility=default)
    target_link_libraries(readscreen ${GLES_LIBRARY})
    add_library(fakegame SHARED fake_game.cpp)
    target_link_libraries(fakegame readscreen ${EGL_LIBRARY} ${GLES_LIBRARY})
    add_executable(fake_start fake_start.cpp)
    target_link_libraries(fake_start fakegame)
    foreach(version 2 3)
        add_test(NAME picture_es${version} COMMAND fake_start ${version} ${CMAKE_CURRENT_BINARY_DIR}/es${version})
        set_tests_properties(picture_es${version} PROPERTIES ENVIRONMENT
            "LD_PRELOAD=$<TARGET_FILE:mcvr>;MCVR_GAME=libfakegame.so;EGL_PLATFORM=surfaceless;LIBGL_ALWAYS_SOFTWARE=1;MESA_GLES_VERSION_OVERRIDE=${version}.0")
    endforeach()

    # As in a VR copy: without preloading, the game asks for our library, which asks for the real ones.
    add_library(GLESvr SHARED ${MAIN}/hook.cpp platform_test.cpp)
    target_link_libraries(GLESvr -Wl,--no-as-needed ${GLES_LIBRARY} ${EGL_LIBRARY} ${CMAKE_DL_LIBS})
    target_link_options(GLESvr PRIVATE -Wl,-Bsymbolic -Wl,--version-script=${MAIN}/exports.map)
    add_library(patchedgame SHARED fake_game.cpp)
    target_link_libraries(patchedgame -Wl,--no-as-needed readscreen GLESvr)
    add_executable(load_start load_start.cpp)
    target_link_libraries(load_start ${CMAKE_DL_LIBS})
    add_test(NAME picture_patched COMMAND load_start $<TARGET_FILE:patchedgame> 3 ${CMAKE_CURRENT_BINARY_DIR}/patched)
    set_tests_properties(picture_patched PROPERTIES ENVIRONMENT
        "MCVR_GAME=libpatchedgame.so;EGL_PLATFORM=surfaceless;LIBGL_ALWAYS_SOFTWARE=1;MESA_GLES_VERSION_OVERRIDE=3.0")

    # As Minecraft 1.1.5: it names only EGL, behind which ours is, and asks that for the functions of OpenGL.
    file(WRITE ${CMAKE_CURRENT_BINARY_DIR}/stub.cpp "")
    add_library(EGv SHARED ${CMAKE_CURRENT_BINARY_DIR}/stub.cpp)
    target_link_libraries(EGv PRIVATE -Wl,--no-as-needed GLESvr ${EGL_LIBRARY})
    foreach(how named table)
        add_library(${how}game SHARED fake_game.cpp)
        target_compile_definitions(${how}game PRIVATE BY_NAME)
        target_link_libraries(${how}game PRIVATE -Wl,--no-as-needed readscreen EGv)
        add_test(NAME picture_${how} COMMAND load_start $<TARGET_FILE:${how}game> 3 ${CMAKE_CURRENT_BINARY_DIR}/${how})
        set_tests_properties(picture_${how} PROPERTIES ENVIRONMENT
            "MCVR_GAME=lib${how}game.so;EGL_PLATFORM=surfaceless;LIBGL_ALWAYS_SOFTWARE=1;MESA_GLES_VERSION_OVERRIDE=3.0")
    endforeach()
    target_compile_definitions(tablegame PRIVATE BY_TABLE)
endif()
