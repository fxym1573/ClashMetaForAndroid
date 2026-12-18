cmake_minimum_required(VERSION 3.0)

# 获取 git hash（兼容无 .git 元数据的源码快照：取不到时使用 fallback）

message(STATUS "CMAKE_CURRENT_SOURCE_DIR= ${CMAKE_CURRENT_SOURCE_DIR}")
execute_process(
  COMMAND git submodule foreach git log -1 --format=%H
  WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}
  OUTPUT_VARIABLE COMMIT_HASH_RAW
  ERROR_QUIET
)
string(REPLACE "\n" ";" COMMIT_HASH_LIST "${COMMIT_HASH_RAW}")
# 过滤掉 "Entering ..." 等噪声行，取第一个 40 位十六进制 hash
set(COMMIT_HASH "")
foreach(_line IN LISTS COMMIT_HASH_LIST)
  string(STRIP "${_line}" _line)
  if(_line MATCHES "^[0-9a-fA-F]{40}$")
    set(COMMIT_HASH "${_line}")
    break()
  endif()
endforeach()
if(COMMIT_HASH STREQUAL "")
  set(COMMIT_HASH "0000000000000000000000000000000000000000")
endif()
string(SUBSTRING ${COMMIT_HASH} 0 7 COMMIT_HASH)
message(STATUS "git hash= ${COMMIT_HASH}")

# 获取分支名称（同样做容错）
execute_process(
  COMMAND git submodule foreach git branch -r --contains ${COMMIT_HASH}
  WORKING_DIRECTORY ${CMAKE_CURRENT_SOURCE_DIR}
  OUTPUT_VARIABLE CURRENT_BRANCH_RAW
  ERROR_QUIET
)
string(REPLACE "\n" ";" CURRENT_BRANCH_LIST "${CURRENT_BRANCH_RAW}")
set(CURRENT_BRANCH "")
foreach(_line IN LISTS CURRENT_BRANCH_LIST)
  string(STRIP "${_line}" _line)
  string(REGEX MATCH "origin/" _matched "${_line}")
  if(_matched AND NOT _line MATCHES "^Entering")
    string(REGEX REPLACE "^.*origin/" "" CURRENT_BRANCH "${_line}")
    string(REGEX REPLACE "[ \t\r\n]" "" CURRENT_BRANCH "${CURRENT_BRANCH}")
    if(NOT CURRENT_BRANCH STREQUAL "")
      break()
    endif()
  endif()
endforeach()
if(CURRENT_BRANCH STREQUAL "")
  set(CURRENT_BRANCH "unknown")
endif()
message(STATUS "git current branch = ${CURRENT_BRANCH}")

# 获取生成时间
string(TIMESTAMP COMPILE_TIME "%y%m%d")
string (REGEX REPLACE "[\n\t\r]" "" COMPILE_TIME ${COMPILE_TIME})
string (REGEX REPLACE "\"" "" COMPILE_TIME ${COMPILE_TIME})

# 生成版本信息
set(GIT_VERSION "${CURRENT_BRANCH}_${COMMIT_HASH}_${COMPILE_TIME}")
message(STATUS "version info = ${GIT_VERSION}")

# 去除空格
string(REGEX REPLACE "[ ]+" "" GIT_VERSION "${GIT_VERSION}")

# 保存变量到文件
configure_file(${CMAKE_CURRENT_SOURCE_DIR}/version.h.in ${CMAKE_CURRENT_SOURCE_DIR}/version.h @ONLY)

project(clash-bridge C)


set(CMAKE_POSITION_INDEPENDENT_CODE on)
set(CMAKE_C_FLAGS_RELEASE "${CMAKE_C_FLAGS_RELEASE} -O3")

set(GO_OUTPUT_BASE ${GO_OUTPUT}/${FLAVOR_NAME})

if ("${CMAKE_BUILD_TYPE}" STREQUAL "Debug")
    set(GO_OUTPUT_BASE "${GO_OUTPUT_BASE}Debug")
elseif ("${CMAKE_BUILD_TYPE}" STREQUAL "Release")
    set(GO_OUTPUT_BASE "${GO_OUTPUT_BASE}Release")
elseif ("${CMAKE_BUILD_TYPE}" STREQUAL "RelWithDebInfo")
    set(GO_OUTPUT_BASE "${GO_OUTPUT_BASE}Release")
else ()
    message(FATAL_ERROR "Unknown build type ${CMAKE_BUILD_TYPE}")
endif ()

include_directories("${GO_OUTPUT_BASE}/${CMAKE_ANDROID_ARCH_ABI}")
include_directories("${GO_SOURCE}")

link_directories("${GO_OUTPUT_BASE}/${CMAKE_ANDROID_ARCH_ABI}")

add_library(bridge SHARED main.c jni_helper.c bridge_helper.c)
target_link_libraries(bridge log clash)
