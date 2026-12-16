cmake_minimum_required(VERSION 3.16)
project(cpp_stock_exchange CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

add_library(matching_engine src/matching_engine.cpp src/protocol.cpp)
target_include_directories(matching_engine PUBLIC include)
if(MSVC)
  target_compile_options(matching_engine PRIVATE /W4)
else()
  target_compile_options(matching_engine PRIVATE -Wall -Wextra -Wpedantic)
endif()

add_executable(stock_exchange src/main.cpp)
target_link_libraries(stock_exchange PRIVATE matching_engine)

enable_testing()
add_executable(test_engine tests/test_engine.cpp)
target_link_libraries(test_engine PRIVATE matching_engine)
add_test(NAME engine_tests COMMAND test_engine)

add_executable(test_protocol tests/test_protocol.cpp)
target_link_libraries(test_protocol PRIVATE matching_engine)
add_test(NAME protocol_tests COMMAND test_protocol)
