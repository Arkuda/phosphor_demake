cmake_minimum_required(VERSION 3.22)
project(phosphor_tinyasr LANGUAGES C)

find_program(CARGO cargo REQUIRED)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(RUST_TARGET aarch64-linux-android)
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(RUST_TARGET x86_64-linux-android)
else()
    message(FATAL_ERROR "Unsupported TinyASR ABI: ${ANDROID_ABI}")
endif()

set(CARGO_DIR "${CMAKE_CURRENT_BINARY_DIR}/cargo")
set(TINYASR_LIB "${CARGO_DIR}/${RUST_TARGET}/release/libtinyasr.a")
file(GLOB_RECURSE RUST_SOURCES CONFIGURE_DEPENDS "${TINYASR_SOURCE_DIR}/src/*.rs")
add_custom_command(
    OUTPUT "${TINYASR_LIB}"
    COMMAND "${CARGO}" build --offline --release --features c-api --target "${RUST_TARGET}"
        --target-dir "${CARGO_DIR}" --manifest-path "${TINYASR_SOURCE_DIR}/Cargo.toml"
    DEPENDS "${TINYASR_SOURCE_DIR}/Cargo.toml" ${RUST_SOURCES}
    VERBATIM
)
add_custom_target(tinyasr_rust DEPENDS "${TINYASR_LIB}")
add_library(phosphor_tinyasr SHARED tinyasr_jni.c)
add_dependencies(phosphor_tinyasr tinyasr_rust)
target_include_directories(phosphor_tinyasr PRIVATE "${TINYASR_SOURCE_DIR}/include")
target_link_libraries(phosphor_tinyasr PRIVATE "${TINYASR_LIB}" dl log m)
target_link_options(phosphor_tinyasr PRIVATE "-Wl,--exclude-libs,ALL")
