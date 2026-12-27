# Include at the end of dit/CMakeLists.txt for the Studio Android engine.
target_sources(dit_engine PRIVATE "${CMAKE_CURRENT_LIST_DIR}/model_fd.c")
target_link_options(dit_engine PRIVATE "-Wl,--wrap=open" "-Wl,--wrap=__open_2" "-Wl,--wrap=fopen")
