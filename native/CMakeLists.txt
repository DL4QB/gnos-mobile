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

set(CODEC2_SOURCES
    codec2/lpc.c
    codec2/nlp.c
    codec2/postfilter.c
    codec2/sine.c
    codec2/codec2.c
    codec2/codec2_fft.c
    codec2/kiss_fft.c
    codec2/kiss_fftr.c
    codec2/interp.c
    codec2/lsp.c
    codec2/mbest.c
    codec2/newamp1.c
    codec2/phase.c
    codec2/quantise.c
    codec2/pack.c
    codec2/lpcnet_freq.c
    codec2/dump.c
    codec2/codebook.c
    codec2/codebookd.c
    codec2/codebookjmv.c
    codec2/codebookge.c
    codec2/codebooknewamp1.c
    codec2/codebooknewamp1_energy.c
)

set(MODEM_CORE_SOURCES
    gnos_modem.c
    dw_stubs.c
    ${DIREWOLF_SOURCES}
    ${CODEC2_SOURCES}
)

if(ANDROID)
    # Gemeinsame Bibliothek mit JNI fuer Gradle externalNativeBuild
    add_library(gnosmodem SHARED
        ${MODEM_CORE_SOURCES}
        jni.c
        codec2_jni.c
    )
    target_include_directories(gnosmodem PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${CMAKE_CURRENT_SOURCE_DIR}/direwolf
        ${CMAKE_CURRENT_SOURCE_DIR}/codec2
    )
    target_compile_definitions(gnosmodem PRIVATE
        HAVE_STRLCPY=1
        HAVE_STRLCAT=1
        CODEC2_MODE_EN_DEFAULT=0
        CODEC2_MODE_2400_EN=1
        CODEC2_MODE_1600_EN=1
        GIT_HASH="2.0.0"
    )
    target_compile_options(gnosmodem PRIVATE -ffunction-sections -fdata-sections)
    target_link_options(gnosmodem PRIVATE -Wl,--gc-sections)
    target_link_libraries(gnosmodem PRIVATE m)
else()
    # Host-Build: statische Bibliothek und Testprogramm
    add_library(gnosmodem_static STATIC
        ${MODEM_CORE_SOURCES}
    )
    target_include_directories(gnosmodem_static PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${CMAKE_CURRENT_SOURCE_DIR}/direwolf
        ${CMAKE_CURRENT_SOURCE_DIR}/codec2
    )
    target_compile_definitions(gnosmodem_static PRIVATE
        CODEC2_MODE_EN_DEFAULT=0
        CODEC2_MODE_2400_EN=1
        CODEC2_MODE_1600_EN=1
        GIT_HASH="2.0.0"
    )
    target_compile_options(gnosmodem_static PRIVATE -ffunction-sections -fdata-sections)
    target_link_options(gnosmodem_static PRIVATE -Wl,--gc-sections)
    target_link_libraries(gnosmodem_static PUBLIC m)

    add_executable(host_test
        host_test.c
    )
    target_link_libraries(host_test PRIVATE gnosmodem_static m)
endif()
