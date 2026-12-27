# Build tools for the app. Only two suppliers: Ubuntu (signed apt archive) and Google (SDK zips).
# Base: the linux/amd64 manifest inside the pinned official ubuntu:24.04 index
# sha256:168a88cc61bdd95c8f871e3903d4e0a525e340c2b28a70dadd6d1503ecc7c391.
FROM ubuntu@sha256:b7521181b30c566b297c6b60a0a59124213353c05552c67c76285ffef2866486
# openssh-server is only for test/run-test.sh; it does not end up in the app.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        openjdk-17-jdk-headless libjsch-java=0.1.55-1 libbcprov-java=1.77-1 zip unzip openssh-server \
 && rm -rf /var/lib/apt/lists/*
COPY dl/ /dl/
COPY SHA256SUMS /dl/
RUN cd /dl && sha256sum -c SHA256SUMS && mkdir /sdk \
 && unzip -q platform-36_r02.zip -d /sdk/platform && unzip -q build-tools_r36_linux.zip -d /sdk/bt \
 && mv /sdk/platform/*/android.jar /sdk/android.jar && mv /sdk/bt/* /sdk/build-tools \
 && rm -rf /dl /sdk/platform /sdk/bt
