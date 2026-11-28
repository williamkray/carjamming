# Android Automotive emulator, layered on the build image (shares its JDK + SDK layers).
ARG BASE_IMAGE=sharkmarmalade-build:latest
FROM ${BASE_IMAGE}

ARG SYSTEM_IMAGE="system-images;android-34-ext9;android-automotive;x86_64"
ENV SYSTEM_IMAGE=${SYSTEM_IMAGE}

# Shared libraries the emulator's bundled Qt/X11 frontend and audio backend need.
RUN apt-get update && apt-get install -y --no-install-recommends \
      libpulse0 libasound2t64 libnss3 libdbus-1-3 libgl1 libegl1 \
      libfontconfig1 libfreetype6 libsm6 libice6 \
      libx11-6 libx11-xcb1 libxext6 libxrender1 libxi6 libxtst6 libxrandr2 \
      libxcursor1 libxcomposite1 libxdamage1 libxfixes3 libxkbfile1 libxkbcommon0 \
      libxkbcommon-x11-0 libxcb1 libxcb-cursor0 libxcb-icccm4 libxcb-image0 \
      libxcb-keysyms1 libxcb-randr0 libxcb-render-util0 libxcb-shape0 \
      libxcb-xinerama0 libxcb-xkb1 libxcb-xfixes0 \
 && rm -rf /var/lib/apt/lists/*

USER root
RUN sdkmanager --install "emulator" "${SYSTEM_IMAGE}" > /dev/null \
 && chmod -R a+rwX ${ANDROID_HOME}

ENV PATH=${ANDROID_HOME}/emulator:${PATH}
