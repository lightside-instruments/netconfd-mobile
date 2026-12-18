set(transport "${CMAKE_CURRENT_SOURCE_DIR}/ssh")
if(ANDROID)
  set(platform android)
  set(library "${CMAKE_CURRENT_BINARY_DIR}/libymssh.so")
  add_library(ymssh SHARED IMPORTED)
else()
  set(platform host)
  if(IOS)
    set(platform ios)
    target_link_libraries(yuma123_mobile PUBLIC "-framework Security" "-framework CoreFoundation")
  endif()
  set(library "${CMAKE_CURRENT_BINARY_DIR}/libymssh.a")
  add_library(ymssh STATIC IMPORTED)
endif()
add_custom_command(OUTPUT "${library}" "${CMAKE_CURRENT_BINARY_DIR}/libymssh.h"
  COMMAND sh build.sh "${library}" "${platform}" "${ANDROID_ABI}" "${CMAKE_C_COMPILER}"
  WORKING_DIRECTORY "${transport}"
  DEPENDS "${transport}/main.go" "${transport}/build.sh" "${transport}/go.mod" "${transport}/go.sum"
  VERBATIM)
add_custom_target(ssh_build DEPENDS "${library}")
add_dependencies(yuma123_mobile ssh_build)
set_target_properties(ymssh PROPERTIES IMPORTED_LOCATION "${library}")
target_include_directories(yuma123_mobile PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
target_link_libraries(yuma123_mobile PUBLIC ymssh)
