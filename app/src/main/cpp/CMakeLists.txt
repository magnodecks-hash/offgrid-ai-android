cmake_minimum_required(VERSION 3.22.1)
project(offgridai LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp source directory (cloned by GitHub Actions or placed at third_party/llama.cpp)
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp not found at ${LLAMA_CPP_DIR}. Run: git clone --depth 1 https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp")
endif()

# Minimal static CPU-only build for maximum compatibility on Android 4.x+ (32-bit ARM & 64-bit ARM)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_BLAS OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)

# Provide POSIX shims (posix_madvise, posix_fadvise, posix_memalign) on Android 4.x–5.x (API 16–22)
add_compile_options(-include "${CMAKE_CURRENT_SOURCE_DIR}/android_compat.h")

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")

add_library(offgridai SHARED
    llama_jni.cpp
    auth_native.cpp
)

target_include_directories(offgridai PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
)

find_library(LOG_LIB log)

target_link_libraries(offgridai
    llama
    ggml
    ${LOG_LIB}
)
