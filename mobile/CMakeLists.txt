cmake_minimum_required(VERSION 3.22)
project(NetconfdMobile C)
set(ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../..")
set(YUMA123 "${ROOT}/yuma123-2.15/netconf")
set(XML "${ROOT}/libxml2" CACHE PATH "libxml2 source")
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
foreach(opt PROGRAMS TESTS ICONV MODULES)
  set(LIBXML2_WITH_${opt} OFF CACHE BOOL "" FORCE)
endforeach()
add_subdirectory("${XML}" xml EXCLUDE_FROM_ALL)
set(src "${YUMA123}/src")
foreach(dir agt ncx)
  file(READ "${src}/${dir}/Makefile.am" makefile)
  string(REGEX MATCHALL "/netconf/src/[a-z]+/[a-zA-Z0-9_]+[.]c" paths "${makefile}")
  foreach(path IN LISTS paths)
    if(NOT path MATCHES "agt_signal.c")
      list(APPEND sources "${YUMA123}/..${path}")
    endif()
  endforeach()
endforeach()
include(port.cmake)
list(REMOVE_ITEM sources "${YUMA123}/../netconf/src/ncx/send_buff.c")
add_library(yuma123_mobile STATIC ${sources} mobile.c interfaces.c camera.c socket_writer.c)
include(ssh.cmake)
target_include_directories(yuma123_mobile PUBLIC include PRIVATE ${ROOT}/libssh2/include ${src}/agt ${src}/mgr ${src}/ncx ${src}/platform ${src}/ydump)
target_compile_definitions(yuma123_mobile PRIVATE LIBXML2_ENABLED DISABLE_YUMA_INTERFACES NCXMOD_SIL_INSTALL_PATH="/nonexistent" SYSCONFDIR="/nonexistent" NETCONFMODULEDIR="/nonexistent" YUMA_DATAROOTDIR="/nonexistent")
target_link_libraries(yuma123_mobile PUBLIC LibXml2 ${CMAKE_DL_LIBS} m)
if(ANDROID OR APPLE)
  target_include_directories(yuma123_mobile PRIVATE compat)
else()
  target_link_libraries(yuma123_mobile PUBLIC crypto)
endif()
if(NOT ANDROID AND NOT APPLE)
  add_executable(smoke smoke.c)
  target_compile_definitions(smoke PRIVATE YM_YANG_DIR="${CMAKE_CURRENT_SOURCE_DIR}/yang")
  target_link_libraries(smoke PRIVATE yuma123_mobile pthread)
endif()
if(IOS)
  enable_language(Swift)
  add_executable(NetconfdMobile MACOSX_BUNDLE ios/NetconfdMobile.swift ios/Camera.swift)
  target_link_libraries(NetconfdMobile PRIVATE yuma123_mobile "-framework AVFoundation")
  target_compile_options(NetconfdMobile PRIVATE -parse-as-library)
  set_target_properties(NetconfdMobile PROPERTIES
    XCODE_ATTRIBUTE_SWIFT_VERSION "5.0"
    XCODE_ATTRIBUTE_SWIFT_OBJC_BRIDGING_HEADER "${CMAKE_CURRENT_SOURCE_DIR}/include/yuma123_mobile.h"
    XCODE_ATTRIBUTE_PRODUCT_BUNDLE_IDENTIFIER "com.lsi.netconfd"
    XCODE_ATTRIBUTE_GENERATE_INFOPLIST_FILE YES
    XCODE_ATTRIBUTE_MARKETING_VERSION "0.3"
    XCODE_ATTRIBUTE_CURRENT_PROJECT_VERSION 4
    XCODE_ATTRIBUTE_INFOPLIST_KEY_NSCameraUsageDescription "Allow authenticated NETCONF clients to take photos with cameras you choose to share."
    XCODE_ATTRIBUTE_INFOPLIST_KEY_CFBundleDisplayName "netconfd-mobile"
    XCODE_ATTRIBUTE_INFOPLIST_KEY_UILaunchScreen_Generation YES
    XCODE_ATTRIBUTE_TARGETED_DEVICE_FAMILY "1"
    MACOSX_BUNDLE_GUI_IDENTIFIER "com.lsi.netconfd"
    MACOSX_BUNDLE_BUNDLE_VERSION 4
    MACOSX_BUNDLE_SHORT_VERSION_STRING "0.3")
  add_custom_command(TARGET NetconfdMobile POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy_directory "${CMAKE_CURRENT_SOURCE_DIR}/yang"
            "$<TARGET_BUNDLE_DIR:NetconfdMobile>/modules" VERBATIM)
  foreach(dir ietf ietf-derived netconfcentral yuma123)
    add_custom_command(TARGET NetconfdMobile POST_BUILD
      COMMAND ${CMAKE_COMMAND} -E copy_directory "${YUMA123}/modules/${dir}"
              "$<TARGET_BUNDLE_DIR:NetconfdMobile>/modules/${dir}" VERBATIM)
  endforeach()
endif()
