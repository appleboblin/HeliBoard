# SPDX-License-Identifier: GPL-3.0-only
cmake_minimum_required(VERSION 3.22.1)
project(latinime_model LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(LLAMA_CPP_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../llama.cpp" CACHE PATH "llama.cpp submodule")
if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp submodule is missing at ${LLAMA_CPP_DIR}; run git submodule update --init")
endif()

# A single CPU-only llama.cpp static library.  OpenMP is off so ggml honours
# n_threads (appleboblin/keyboard-model#39), and no BLAS, Vulkan, OpenCL, CUDA
# or Metal backend is built.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_IS_DEV OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(GGML_CPU ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BLAS OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_ACCELERATE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_RPC OFF CACHE BOOL "" FORCE)

if(ANDROID AND ANDROID_ABI STREQUAL "arm64-v8a")
    # The arm64 model library is built for ARMv8.2-A with dot product and FP16.
    # The app checks HWCAP at runtime in latinime_cpu_features, built at the
    # baseline, and never loads liblatinime_model.so without them. x86_64 stays
    # as it is.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "ggml: CPU architecture for ARM" FORCE)
endif()

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama.cpp" EXCLUDE_FROM_ALL)

if(ANDROID)
    # llama.cpp calls posix_madvise(), which bionic declares from API 23 only;
    # the app supports API 21.
    target_compile_options(llama PRIVATE
        -include "${CMAKE_CURRENT_SOURCE_DIR}/android_compat.h")
endif()

add_library(latinime_model SHARED
    english_model.cpp
    letter_table.cpp
    json.cpp
    sha256.cpp
    jni_bridge.cpp
)
if(ANDROID)
    # Small baseline library for the runtime CPU check, loaded before
    # liblatinime_model.so. It is deliberately not built with GGML_CPU_ARM_ARCH.
    add_library(latinime_cpu_features SHARED cpu_features.cpp)
    target_link_options(latinime_cpu_features PRIVATE "-Wl,--strip-all")
endif()
target_include_directories(latinime_model PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")
target_link_libraries(latinime_model PRIVATE llama)
if(CMAKE_CXX_COMPILER_ID MATCHES "GNU|Clang")
    target_compile_options(latinime_model PRIVATE -ffp-contract=off)
endif()
if(ANDROID)
    # Ship the library stripped in every build type, debug included.
    target_link_options(latinime_model PRIVATE "-Wl,--strip-all")
endif()

if(NOT ANDROID)
    set(JAVA_HOME_DIR "${JAVA_HOME}")
    if(NOT JAVA_HOME_DIR AND DEFINED ENV{JAVA_HOME})
        set(JAVA_HOME_DIR "$ENV{JAVA_HOME}")
    endif()
    find_path(JNI_HEADER jni.h
        HINTS "${JAVA_HOME_DIR}/include"
        REQUIRED
    )
    if(APPLE)
        set(JNI_PLATFORM_SUBDIR "darwin")
    elseif(WIN32)
        set(JNI_PLATFORM_SUBDIR "win32")
    else()
        set(JNI_PLATFORM_SUBDIR "linux")
    endif()
    find_path(JNI_MD_HEADER jni_md.h
        HINTS "${JAVA_HOME_DIR}/include/${JNI_PLATFORM_SUBDIR}"
        REQUIRED
    )
    target_include_directories(latinime_model PRIVATE
        "${JNI_HEADER}"
        "${JNI_MD_HEADER}"
    )
    find_package(Threads REQUIRED)
    target_link_libraries(latinime_model PRIVATE Threads::Threads)
endif()
