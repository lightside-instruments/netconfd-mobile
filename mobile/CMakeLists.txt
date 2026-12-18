cmake_minimum_required(VERSION 3.22)
project(YumaMobile C)
set(ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../..")
set(YUMA "${ROOT}/yuma123/netconf" CACHE PATH "Yuma123 netconf folder")
set(XML "${ROOT}/libxml2" CACHE PATH "libxml2 source")
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
foreach(opt PROGRAMS TESTS ICONV MODULES)
  set(LIBXML2_WITH_${opt} OFF CACHE BOOL "" FORCE)
endforeach()
add_subdirectory("${XML}" xml EXCLUDE_FROM_ALL)
set(src "${YUMA}/src")
foreach(dir agt ncx)
  file(READ "${src}/${dir}/Makefile.am" makefile)
  string(REGEX MATCHALL "/netconf/src/[a-z]+/[a-zA-Z0-9_]+[.]c" paths "${makefile}")
  foreach(path IN LISTS paths)
    if(NOT path MATCHES "agt_signal.c")
      list(APPEND sources "${YUMA}/..${path}")
    endif()
  endforeach()
endforeach()
include(port.cmake)
add_library(yuma_mobile STATIC ${sources} mobile.c)
target_include_directories(yuma_mobile PUBLIC include PRIVATE ${ROOT}/libssh2/include ${src}/agt ${src}/mgr ${src}/ncx ${src}/platform ${src}/ydump)
target_compile_definitions(yuma_mobile PRIVATE LIBXML2_ENABLED DISABLE_YUMA_INTERFACES NCXMOD_SIL_INSTALL_PATH="/nonexistent" SYSCONFDIR="/nonexistent" NETCONFMODULEDIR="/nonexistent" YUMA_DATAROOTDIR="/nonexistent")
target_link_libraries(yuma_mobile PUBLIC LibXml2 ${CMAKE_DL_LIBS} m)
if(ANDROID OR APPLE)
  target_include_directories(yuma_mobile PRIVATE compat)
else()
  target_link_libraries(yuma_mobile PUBLIC crypto)
endif()
if(NOT ANDROID AND NOT APPLE)
  add_executable(smoke smoke.c)
  target_link_libraries(smoke PRIVATE yuma_mobile pthread)
endif()
if(IOS)
  enable_language(Swift)
  add_executable(YumaPhone MACOSX_BUNDLE ios/YumaPhone.swift)
  target_link_libraries(YumaPhone PRIVATE yuma_mobile)
  target_compile_options(YumaPhone PRIVATE -parse-as-library)
  set_target_properties(YumaPhone PROPERTIES
    XCODE_ATTRIBUTE_SWIFT_VERSION "5.0"
    XCODE_ATTRIBUTE_SWIFT_OBJC_BRIDGING_HEADER "${CMAKE_CURRENT_SOURCE_DIR}/include/yuma_mobile.h"
    XCODE_ATTRIBUTE_PRODUCT_BUNDLE_IDENTIFIER "com.lsi.netconfd"
    XCODE_ATTRIBUTE_GENERATE_INFOPLIST_FILE YES
    XCODE_ATTRIBUTE_INFOPLIST_KEY_UILaunchScreen_Generation YES
    XCODE_ATTRIBUTE_TARGETED_DEVICE_FAMILY "1"
    MACOSX_BUNDLE_GUI_IDENTIFIER "com.lsi.netconfd"
    MACOSX_BUNDLE_BUNDLE_VERSION 1
    MACOSX_BUNDLE_SHORT_VERSION_STRING "1.0")
  foreach(dir ietf ietf-derived netconfcentral yuma123)
    add_custom_command(TARGET YumaPhone POST_BUILD
      COMMAND ${CMAKE_COMMAND} -E copy_directory "${YUMA}/modules/${dir}"
              "$<TARGET_BUNDLE_DIR:YumaPhone>/modules/${dir}" VERBATIM)
  endforeach()
endif()
