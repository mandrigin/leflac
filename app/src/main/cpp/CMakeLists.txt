cmake_minimum_required(VERSION 3.22.1)

project("flacplayer")

add_library(
        flacplayer
        SHARED
        native-lib.cpp
)

find_library(
        log-lib
        log
)

target_link_libraries(
        flacplayer
        ${log-lib}
)

if(LE_AIRPLAY)
    add_subdirectory(../../../../third_party/airplay sender)
    add_library(leairplay SHARED ../../airplay/cpp/output.cpp)
    target_link_libraries(leairplay PRIVATE raop)
    target_link_options(leairplay PRIVATE "-Wl,-z,max-page-size=16384")
endif()
