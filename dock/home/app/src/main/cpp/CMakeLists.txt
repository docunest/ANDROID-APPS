# AirPlay receiver for Video → Screen (cast/). The protocol is UxPlay's library (GPL-3.0 / LGPL-2.1, github.com/FDH2/UxPlay),
# with libplist (LGPL-2.1) and BoringSSL. Fetched at a fixed commit at build time, used unmodified.
cmake_minimum_required(VERSION 3.22)
project(cast C)
set(CMAKE_C_STANDARD 11)
include(FetchContent)
FetchContent_Declare(uxplay GIT_REPOSITORY https://github.com/FDH2/UxPlay GIT_TAG 026f9ba0a59d41002958e32f594c50d4be12c687)
FetchContent_Declare(libplist GIT_REPOSITORY https://github.com/libimobiledevice/libplist GIT_TAG 2117b8fdb6b4096455bd2041a63e59a028120136)
# Only the sources: their own build files look for desktop libraries.
foreach(d uxplay libplist)
  FetchContent_GetProperties(${d})
  if(NOT ${d}_POPULATED)
    FetchContent_Populate(${d})
  endif()
endforeach()
find_package(boringssl REQUIRED CONFIG)

file(GLOB PLIST ${libplist_SOURCE_DIR}/src/*.c ${libplist_SOURCE_DIR}/libcnary/node.c ${libplist_SOURCE_DIR}/libcnary/node_list.c)
add_library(plist STATIC ${PLIST})
target_include_directories(plist PUBLIC ${libplist_SOURCE_DIR}/include PRIVATE ${libplist_SOURCE_DIR}/src ${libplist_SOURCE_DIR}/libcnary/include)
target_compile_definitions(plist PRIVATE PACKAGE_VERSION="2.6.0" HAVE_STRNDUP HAVE_STPCPY HAVE_STPNCPY HAVE_GMTIME_R HAVE_LOCALTIME_R HAVE_TIMEGM HAVE_TM_TM_GMTOFF HAVE_TM_TM_ZONE)
target_compile_options(plist PRIVATE -w)

set(L ${uxplay_SOURCE_DIR}/lib)
file(GLOB AIR ${L}/*.c ${L}/playfair/*.c ${L}/fairplay_v2/*.c ${L}/llhttp/*.c ${L}/mdnsd/*.c)
add_library(cast SHARED cast.c ${AIR})
target_include_directories(cast PRIVATE ${L} ${L}/playfair ${L}/fairplay_v2 ${L}/llhttp ${L}/mdnsd)
target_compile_definitions(cast PRIVATE NOHOLD PLIST_210 PLIST_230 _REENTRANT _FILE_OFFSET_BITS=64 _GNU_SOURCE)
# BoringSSL has no base64 stream; cast.c brings its own pk_to_base64 instead of the library's.
set_source_files_properties(${L}/crypto.c PROPERTIES COMPILE_DEFINITIONS "pk_to_base64=unused_pk_to_base64;BIO_f_base64=BIO_s_mem")
target_compile_options(cast PRIVATE -O2 -w -fvisibility=hidden)
target_link_libraries(cast PRIVATE plist boringssl::crypto_static log)
target_link_options(cast PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)

# The raw car data relay (dock/home/canrelay): a program, not a library; the name makes it part of the APK. Run as root by core/Relay.kt.
add_executable(canrelay ${CMAKE_CURRENT_SOURCE_DIR}/../../../../canrelay/canrelay.c)
target_compile_options(canrelay PRIVATE -O2 -w)
set_target_properties(canrelay PROPERTIES PREFIX "lib" SUFFIX ".so")
