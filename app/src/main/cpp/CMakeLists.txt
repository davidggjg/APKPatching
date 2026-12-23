cmake_minimum_required(VERSION 3.22)
project(patchwork CXX)

add_library(heap_override SHARED heap_override.cpp)
target_compile_options(heap_override PRIVATE -Oz -fvisibility=hidden)
target_link_options(heap_override PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(heap_override dl)
