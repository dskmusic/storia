cmake_minimum_required(VERSION 3.22.1)
project(storiallm CXX)

# libllama.so / libggml*.so oficiales de llama.cpp b13019 (android-arm64), ya empaquetados en src/main/jniLibs.
set(LLAMA_LIBS ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI})
add_library(llama SHARED IMPORTED)
set_target_properties(llama PROPERTIES IMPORTED_LOCATION ${LLAMA_LIBS}/libllama.so)
add_library(ggml-base SHARED IMPORTED)
set_target_properties(ggml-base PROPERTIES IMPORTED_LOCATION ${LLAMA_LIBS}/libggml-base.so)
add_library(ggml SHARED IMPORTED)
set_target_properties(ggml PROPERTIES IMPORTED_LOCATION ${LLAMA_LIBS}/libggml.so)

add_library(storiallm SHARED storia_llm.cpp)
target_include_directories(storiallm PRIVATE include)
target_compile_options(storiallm PRIVATE -Wno-deprecated-declarations)
target_link_libraries(storiallm llama ggml ggml-base android log)
# Páginas de 16 KB (Android 15+).
target_link_options(storiallm PRIVATE -Wl,-z,max-page-size=16384)

# Ampliación de imágenes: Real-ESRGAN x4v3 con ncnn (estático, Vulkan en la GPU y CPU como respaldo).
set(ncnn_DIR ${CMAKE_CURRENT_SOURCE_DIR}/ncnn/${ANDROID_ABI}/lib/cmake/ncnn)
find_package(ncnn REQUIRED)
add_library(storiasr SHARED storia_sr.cpp)
target_link_libraries(storiasr ncnn android)
# OpenMP estático (no hay libomp.so que empaquetar) y páginas de 16 KB (Android 15+).
target_link_options(storiasr PRIVATE -static-openmp -fopenmp -Wl,-z,max-page-size=16384)
