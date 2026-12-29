# Stage 1 - build the webapp
FROM docker.io/node:26-trixie AS build-webapp
WORKDIR /usr/src/app

# first copy only dependency definitions, because these change less often and therefore allow docker to cache the build results better
COPY tdt-webapp/package.json tdt-webapp/yarn.lock tdt-webapp/.yarnrc.yml ./
# Node no longer ships with corepack, which provides the Yarn version pinned in package.json
RUN npm install --global corepack && corepack enable
RUN yarn install --immutable

COPY tdt-webapp/ ./
RUN yarn install --immutable
RUN yarn run build

# Stage 2 - build the server
FROM docker.io/eclipse-temurin:21-jdk-noble AS build-server
WORKDIR /opt/tdt-src/

COPY tdt-server/gradle/ ./gradle/
COPY tdt-server/gradlew ./
# just to download the Gradle wrapper
RUN ./gradlew --version

# first copy only dependency definitions and main classes, because these change less often and therefore allow docker to cache the build results better
COPY tdt-server/build.gradle.kts tdt-server/settings.gradle.kts ./
COPY tdt-server/src/main/java/net/czedik/hermann/tdt/Application.java \
     ./src/main/java/net/czedik/hermann/tdt/Application.java
COPY tdt-server/src/test/java/net/czedik/hermann/tdt/ApplicationUnitTests.java \
     ./src/test/java/net/czedik/hermann/tdt/ApplicationUnitTests.java
RUN ./gradlew -i --no-daemon --build-cache --stacktrace build

# now copy everything
COPY tdt-server/ ./
# including the webapp resources generated in the stage 1
COPY --from=build-webapp /usr/src/app/dist/ ./src/main/resources/public/
RUN ./gradlew -i --no-daemon --build-cache --stacktrace build
