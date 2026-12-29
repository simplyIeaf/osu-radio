cmake_minimum_required(VERSION 3.22.1)
project(osuradiostretch CXX)

add_library(osuradiostretch SHARED stretch_jni.cpp)

target_include_directories(osuradiostretch PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_features(osuradiostretch PRIVATE cxx_std_17)
target_compile_options(osuradiostretch PRIVATE -O3 -ffast-math)
target_link_options(osuradiostretch PRIVATE -Wl,-z,max-page-size=16384)
