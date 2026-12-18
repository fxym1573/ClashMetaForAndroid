cmake_minimum_required(VERSION 3.0)

# 获取内核版本信息
# 直接从父仓库的 gitlink 读取 submodule commit，不依赖 submodule 是否被检出，
# 也不依赖远程跟踪分支（GitHub Actions 浅克隆下 git branch -r / submodule foreach 均取不到）。
# 分支名从 .gitmodules 的 branch = 行读取。

message(STATUS "CMAKE_CURRENT_SOURCE_DIR= ${CMAKE_CURRENT_SOURCE_DIR}")

# 父仓库根目录：core/src/main/cpp -> 上溯四级到仓库根
get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../" ABSOLUTE)

# 1) submodule commit = 父仓库 gitlink 记录的 hash
set(COMMIT_HASH "")
execute_process(
  COMMAND git rev-parse HEAD:core/src/foss/golang/clash
  WORKING_DIRECTORY "${REPO_ROOT}"
  OUTPUT_VARIABLE COMMIT_HASH_RAW
  ERROR_QUIET
)
string(STRIP "${COMMIT_HASH_RAW}" COMMIT_HASH_RAW)
string(LENGTH "${COMMIT_HASH_RAW}" HASH_LEN)
if(HASH_LEN EQUAL 40)
  string(SUBSTRING "${COMMIT_HASH_RAW}" 0 7 COMMIT_HASH)
endif()
if(COMMIT_HASH STREQUAL "")
  set(COMMIT_HASH "0000000")
endif()
message(STATUS "git hash= ${COMMIT_HASH}")

# 2) 分支名 = .gitmodules 中 clash-foss 的 branch
set(CURRENT_BRANCH "")
file(STRINGS "${REPO_ROOT}/.gitmodules" GITMODULES_LINES)
foreach(_line IN LISTS GITMODULES_LINES)
  string(STRIP "${_line}" _line)
  if(_line MATCHES "^branch[ \t]*=[ \t]*(.+)$")
    string(STRIP "${CMAKE_MATCH_1}" CURRENT_BRANCH)
    break()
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
