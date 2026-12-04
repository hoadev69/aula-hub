cmake_minimum_required(VERSION 3.22.1)
project("aula_hidraw")

add_library(
    hidraw_jni
    SHARED
    hidraw_jni.cpp
)

target_link_libraries(
    hidraw_jni
    log
)
