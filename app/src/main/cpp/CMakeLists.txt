cmake_minimum_required(VERSION 3.12)
project(silk)


IF (WIN32)
   include_directories(jni_include/inc_win)
ELSEIF (APPLE)
    include_directories(jni_include/inc_mac)
ELSEIF (UNIX)
    include_directories(jni_include/inc_linux)
ENDIF ()

AUX_SOURCE_DIRECTORY(src SRC_DIR)
AUX_SOURCE_DIRECTORY(bind SRC_DIR)

include_directories(src interface javah)

set(CMAKE_ANDROID_ARM_MODE ON)
set(CMAKE_ANDROID_ARM_NEON ON)
set(CMAKE_ANDROID_STL_TYPE system )

add_library(silk SHARED ${SRC_DIR})
