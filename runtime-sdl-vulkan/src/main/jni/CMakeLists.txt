cmake_minimum_required(VERSION 3.22.1)

project("mcl_runtime")

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)

find_package(bytehook REQUIRED CONFIG)

include_directories(${CMAKE_CURRENT_SOURCE_DIR})

add_library(
    mcl_runtime
    SHARED
    mcl_env.c
    mcl_bridge.c
    jre_launcher.c
    native_hooks/exit_hook.c
    native_hooks/chmod_hook.c
    native_hooks/sdl_hook.c
    native_hooks/sdl_dlopen_hook.c
)

target_link_libraries(
    mcl_runtime
    PRIVATE
    bytehook::bytehook
    log
    dl
    android
)

add_library(
    vkshim
    SHARED
    vkshim/vkshim.c
)

target_link_libraries(
    vkshim
    PRIVATE
    log
    dl
)

if(CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
    add_subdirectory(third_party/libadrenotools)
    target_link_libraries(vkshim PRIVATE adrenotools)
    target_compile_definitions(vkshim PRIVATE MCL_HAS_ADRENOTOOLS=1)
endif()

add_library(
    vulkan_checker
    SHARED
    vulkan_check/vulkan_checker.c
)

target_link_libraries(
    vulkan_checker
    PRIVATE
    log
    dl
)

add_library(
    flite
    SHARED
    flite_stub.c
)

add_library(
    flite_cmu_us_kal16
    SHARED
    flite_voice_stub.c
)
