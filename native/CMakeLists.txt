cmake_minimum_required(VERSION 3.22.1)
project(gnosmodem C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

add_compile_definitions(MAJOR_VERSION=1 MINOR_VERSION=8)

set(DIREWOLF_SOURCES
    direwolf/ax25_pad.c
    direwolf/demod.c
    direwolf/demod_psk.c
    direwolf/dsp.c
    direwolf/fcs_calc.c
    direwolf/fx25_encode.c
    direwolf/fx25_extract.c
    direwolf/fx25_init.c
    direwolf/fx25_rec.c
    direwolf/fx25_send.c
    direwolf/gen_tone.c
    direwolf/hdlc_rec.c
    direwolf/hdlc_rec2.c
    direwolf/hdlc_send.c
    direwolf/multi_modem.c
    direwolf/rrbb.c
)

set(MODEM_CORE_SOURCES
    gnos_modem.c
    dw_stubs.c
    ${DIREWOLF_SOURCES}
)

if(ANDROID)
    # Gemeinsame Bibliothek mit JNI fuer Gradle externalNativeBuild
    add_library(gnosmodem SHARED
        ${MODEM_CORE_SOURCES}
        jni.c
    )
    target_include_directories(gnosmodem PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${CMAKE_CURRENT_SOURCE_DIR}/direwolf
    )
    target_compile_definitions(gnosmodem PRIVATE
        HAVE_STRLCPY=1
        HAVE_STRLCAT=1
    )
    target_link_libraries(gnosmodem PRIVATE m)
else()
    # Host-Build: statische Bibliothek und Testprogramm
    add_library(gnosmodem_static STATIC
        ${MODEM_CORE_SOURCES}
    )
    target_include_directories(gnosmodem_static PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${CMAKE_CURRENT_SOURCE_DIR}/direwolf
    )
    target_link_libraries(gnosmodem_static PUBLIC m)

    add_executable(host_test
        host_test.c
    )
    target_link_libraries(host_test PRIVATE gnosmodem_static m)
endif()
