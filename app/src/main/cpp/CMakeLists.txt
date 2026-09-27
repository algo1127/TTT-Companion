cmake_minimum_required(VERSION 3.22.1)
project("mnn_jni")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(mnn_jni SHARED mnn_jni.cpp)

set(JNI_LIBS_DIR ${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI})

add_library(MNN SHARED IMPORTED)
set_target_properties(MNN PROPERTIES IMPORTED_LOCATION ${JNI_LIBS_DIR}/libMNN.so)

add_library(llm SHARED IMPORTED)
set_target_properties(llm PROPERTIES IMPORTED_LOCATION ${JNI_LIBS_DIR}/libllm.so)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(
    mnn_jni
    MNN
    llm
    ${log-lib}
    ${android-lib}
)
