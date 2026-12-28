cmake_minimum_required(VERSION 3.22.1)
project(torsher_vr LANGUAGES CXX)

find_package(OpenXR REQUIRED CONFIG)
add_library(torsher_vr SHARED vr.cpp)
target_compile_features(torsher_vr PRIVATE cxx_std_17)
target_compile_definitions(torsher_vr PRIVATE XR_USE_PLATFORM_ANDROID XR_USE_GRAPHICS_API_OPENGL_ES)
target_link_libraries(torsher_vr PRIVATE OpenXR::openxr_loader OpenXR::headers EGL GLESv3 log)
