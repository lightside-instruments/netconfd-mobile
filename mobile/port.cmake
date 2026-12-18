# Adapt only generated copies. Leave the desktop yuma123 tree intact.
function(port file)
  list(REMOVE_ITEM sources "${YUMA123}/../netconf/src/${file}.c")
  get_filename_component(name "${file}" NAME)
  file(READ "${src}/${file}.c" code)
  if(name STREQUAL "val")
    string(REPLACE "static ssize_t writer_fn(void *cookie, const void *buffer, size_t size)" "static int writer_fn(void *cookie, const char *buffer, int size)" code "${code}")
    string(REGEX REPLACE "    cookie_io_functions_t io_functions;|    io_functions[.][^;]+;" "" code "${code}")
    string(REPLACE "fopencookie (&ser, \"w\", io_functions)" "funopen(&ser, NULL, writer_fn, NULL, NULL)" code "${code}")
  elseif(name STREQUAL "agt_yang_library")
    string(REPLACE "SHA1(modules_state_str, strlen(modules_state_str), hash);"
      "if (!SHA1(modules_state_str, strlen(modules_state_str), hash)) { free(modules_state_str); return ERR_NCX_OPERATION_FAILED; }" code "${code}")
  elseif(name STREQUAL "ses")
    # libxml2 2.15 rejects a newline before an injected XML declaration.
    string(REPLACE "if (needfirstnl || needprolog)" "if (needfirstnl || (needprolog && LIBXML_VERSION < 21500))" code "${code}")
  elseif(name STREQUAL "ncxmod")
    string(PREPEND code "extern const char *ym_home(void);\n")
    string(REPLACE "getenv(USER_HOME)" "ym_home()" code "${code}")
    # Tilde expansion normally prefers the OS account over HOME. Mobile
    # app accounts can point at a directory the app cannot write.
    string(REPLACE "pw = getpwuid(self);" "return (const xmlChar *)ym_home();" code "${code}")
    string(REPLACE "uid_t self = geteuid();" "" code "${code}")
    string(REPLACE "if (!pw)\n            return (const xmlChar *)ncxmod_home;" "" code "${code}")
  elseif(name STREQUAL "agt")
    # An early startup failure can occur before the CLI value tree exists.
    string(REPLACE "agt_nmda_cleanup();" "if (agt_cli_get_valset()) agt_nmda_cleanup();" code "${code}")
  elseif(name STREQUAL "agt_ncxserver")
    string(PREPEND code "#include <stddef.h>\nextern int ym_stopping(void);\nextern void ym_ready(void);\n")
    # The original loop clears scb before checking deferred bytes. Re-fetch
    # live sessions after dispatch, which can also have closed the session.
    string(REPLACE "if(scb && scb->indefer_len>0) {" [=[
            for (i = 0; !done && i <= maxrdnum; ++i) {
                if (i == ncxsock || !FD_ISSET(i, &active_fd_set)) continue;
                scb = def_reg_find_scb(i);
                if (!scb || !scb->indefer_len || scb->state >= SES_ST_SHUTDOWN_REQ) continue;
                done2 = TRUE;
    ]=] code "${code}")
    string(REPLACE "F_SETFD, O_NONBLOCK" "F_SETFL, O_NONBLOCK" code "${code}")
    string(REPLACE "SUN_LEN(&name)" "offsetof(struct sockaddr_un, sun_path) + strlen(name.sun_path)" code "${code}")
    string(REPLACE "unlink(NCXSERVER_SOCKNAME)" "unlink(profile->agt_ncxserver_sockname)" code "${code}")
    string(REPLACE "agt_shutdown_requested()" "(ym_stopping() || agt_shutdown_requested())" code "${code}")
    string(REPLACE "maxwrnum = maxrdnum = ncxsock;" "maxwrnum = maxrdnum = ncxsock; ym_ready();" code "${code}")
    string(REPLACE "S_IRGRP | S_IWGRP |" "" code "${code}")
    string(REPLACE "S_IROTH | S_IWOTH" "0" code "${code}")
  endif()
  if(ANDROID AND (name STREQUAL "agt" OR name STREQUAL "agt_ncxserver"))
    # Include the failing stage without logging RPC payloads or credentials.
    string(PREPEND code "#include <android/log.h>\n#include <errno.h>\n")
    foreach(result res ERR_NCX_OPERATION_FAILED)
      string(REPLACE "return ${result};"
        "do { if (${result} != NO_ERR) __android_log_print(ANDROID_LOG_ERROR, \"NetconfdMobile\", \"%s:%d failed (%d), errno %d\", __func__, __LINE__, ${result}, errno); return ${result}; } while (0);" code "${code}")
    endforeach()
  endif()
  if(name STREQUAL "agt_ncxserver" AND
     (NOT code MATCHES "ncxsock; ym_ready" OR code MATCHES "unlink[(]NCXSERVER_SOCKNAME" OR code MATCHES "S_IWOTH"))
    message(FATAL_ERROR "Incompatible yuma123 server loop. Review mobile socket adaptations.")
  endif()
  set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${src}/${file}.c")
  file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/${name}.c" "${code}")
  set(sources ${sources} "${CMAKE_CURRENT_BINARY_DIR}/${name}.c" PARENT_SCOPE)
endfunction()
port(agt/agt)
port(agt/agt_ncxserver)
if(ANDROID OR APPLE)
  port(ncx/val)
  port(agt/agt_yang_library)
endif()
port(ncx/ncxmod)
port(ncx/ses)
