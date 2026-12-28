# Everything a build needs, so that builds themselves run without a network. Suppliers: Ubuntu (signed apt archive),
# Google (SDK zips, Google Maven), Gradle, and Maven Central. All pinned, here, in SHA256SUMS and in gradle/verification-metadata.xml, except the packages from apt: those are signed, but come in their latest version.
# The official ubuntu:24.04, by the digest of its index: Docker takes the image for this computer's own processor.
FROM --platform=linux/amd64 ubuntu@sha256:168a88cc61bdd95c8f871e3903d4e0a525e340c2b28a70dadd6d1503ecc7c391 AS intel

FROM ubuntu@sha256:168a88cc61bdd95c8f871e3903d4e0a525e340c2b28a70dadd6d1503ecc7c391 AS base
# Google only makes aapt2 and zipalign for Intel. On ARM just those are emulated, with these libraries; the rest runs natively.
COPY --from=intel /usr/lib/x86_64-linux-gnu/ /usr/lib/x86_64-linux-gnu/
COPY --from=intel /usr/lib64/ /usr/lib64/
RUN [ -e /lib64 ] || ln -s usr/lib64 /lib64
# openssh-server is only for the tests; it does not end up in the app.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        openjdk-17-jdk-headless unzip openssh-server gnupg curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*
COPY toolchain/dl/*.zip toolchain/SHA256SUMS toolchain/platform-37.1.xml /dl/
RUN cd /dl && sha256sum -c SHA256SUMS && mkdir -p /sdk/platforms /sdk/build-tools \
 && unzip -q platform-37.1_r01.zip -d /sdk/platforms && cp platform-37.1.xml /sdk/platforms/android-37.1/package.xml \
 && unzip -q build-tools_r36_linux.zip -d /tmp/bt && mv /tmp/bt/* /sdk/build-tools/36.0.0 \
 && unzip -q gradle-9.9.4-bin.zip -d /opt && ln -s /opt/gradle-9.9.4/bin/gradle /usr/local/bin/gradle \
 && rm -rf /dl /tmp/bt
ENV ANDROID_HOME=/sdk GRADLE_USER_HOME=/gradle LC_ALL=C.UTF-8

# Downloads the plugins and libraries, for a stand-in app. Gradle checks each file against gradle/verification-metadata.xml first.
FROM base
COPY . /warm/
RUN cd /warm && cp -r toolchain/stub/. . && gradle --no-daemon -q assembleDebug assembleRelease lintRelease testDebugUnitTest \
 && rm -rf /warm /gradle/daemon /root/.android
