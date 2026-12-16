cmake_minimum_required(VERSION 3.22.1)
project(sonora_ffmpeg C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

if(NOT FFMPEG_INCLUDE_DIR OR NOT FFMPEG_LIB_DIR)
    message(FATAL_ERROR "FFMPEG_INCLUDE_DIR and FFMPEG_LIB_DIR must be provided by Gradle")
endif()

foreach(ff_lib avutil swresample avcodec avformat)
    add_library(${ff_lib} SHARED IMPORTED)
    set_target_properties(${ff_lib} PROPERTIES
        IMPORTED_LOCATION "${FFMPEG_LIB_DIR}/${ANDROID_ABI}/lib${ff_lib}.so"
    )
endforeach()

add_library(sonora_ffmpeg SHARED
    sonora_ffmpeg.c
    sonora_jni.c
)

target_include_directories(sonora_ffmpeg PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${FFMPEG_INCLUDE_DIR}
)

target_compile_options(sonora_ffmpeg PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(sonora_ffmpeg PRIVATE
    -Wl,-z,max-page-size=16384
)

find_library(log-lib log)

target_link_libraries(sonora_ffmpeg
    avformat
    avcodec
    swresample
    avutil
    ${log-lib}
)
