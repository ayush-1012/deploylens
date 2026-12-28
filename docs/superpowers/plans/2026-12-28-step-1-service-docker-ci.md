# Step 1: Service, tests, Docker, CI Implementation Plan

> **Who executes this:** the learner writes the code. The assistant explains, reviews and helps with repetitive work. Do not hand these tasks to coding agents.

**Goal:** A tested Spring Boot service that one command runs, and that GitHub Actions tests and packages on every push.

**Architecture:** One Spring Boot application in `backend/`, leaving room for `frontend/` later. Health comes from Spring Boot Actuator; one small endpoint of your own reports the running version.

**Tech Stack:** Java 25, Spring Boot 4.2.1, Maven wrapper, JUnit, Docker, Docker Compose, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-27-deploylens-v1-design.md`

## Global Constraints

- Java 25, Spring Boot 4.2.1.
- Package `com.deploylens`.
- No database, login or frontend in this step.
- No secrets in Git.
- Every command below runs from the repository root unless it starts with `cd`.

## Review Focus

- `APP_VERSION` not set: the service still starts and reports `dev` (test in Task 2).
- Someone requests `/actuator/env`: 404, because it could leak configuration (test in Task 1).
- The container runs as a non-root user (check in Task 3).
- A failing test must stop the image build in CI (exercise in Task 4).

## How each task goes

Read the idea, write the code, run the check, do the break-it exercise, then ask for review before committing.

---

### Task 1: An application that reports its health

**Idea:** a *starter* is a bundle of libraries. Spring Boot sees what is on the classpath and configures it for you (*auto-configuration*). Actuator adds operational endpoints such as health.

**Files:**
- Create: `backend/` (generated), `backend/src/test/java/com/deploylens/HttpTest.java`

- [ ] **Step 1: Generate the project**

```bash
mkdir backend && cd backend
curl -s https://start.spring.io/starter.tgz -d type=maven-project -d language=java -d bootVersion=4.2.1 -d javaVersion=25 -d groupId=com.deploylens -d artifactId=deploylens -d name=deploylens -d packageName=com.deploylens -d dependencies=web,actuator | tar -xzf -
```

Warnings about `LIBARCHIVE.creationtime` are harmless. Open `pom.xml` and find the two starters you asked for.

- [ ] **Step 2: Write the test**

```java
package com.deploylens;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HttpTest {

    @LocalServerPort
    int port;

    private HttpResponse<String> get(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthIsUp() throws Exception {
        var response = get("/actuator/health");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }

    @Test
    void environmentIsNotExposed() throws Exception {
        assertThat(get("/actuator/env").statusCode()).isEqualTo(404);
    }
}
```

- [ ] **Step 3: Run the tests**

Run: `cd backend && ./mvnw test`
Expected: `Tests run: 3, Failures: 0` and `BUILD SUCCESS`. These pass immediately because Actuator already does the work.

- [ ] **Step 4: Run the application**

Run: `cd backend && ./mvnw spring-boot:run`, then in a second terminal `curl localhost:8080/actuator/health`
Expected: a body containing `"status":"UP"`. Stop with Ctrl+C.

- [ ] **Step 5: Break it.** Start the application twice. Read the second one's error from the bottom up and say what it means. Then start it on another port using a setting, without editing code.

- [ ] **Step 6: Commit**

```bash
git add README.md docs backend
git commit -m "feat: spring boot service with health check"
```

---

### Task 2: Your first endpoint

**Idea:** Spring creates your controller (a *bean*) and passes its constructor what it needs (*dependency injection*). Configuration comes from outside the code, so the same build behaves differently per environment.

**Files:**
- Create: `backend/src/main/java/com/deploylens/VersionController.java`
- Modify: `backend/src/main/resources/application.properties`, `HttpTest.java`

**Interfaces:**
- Produces: `GET /api/version` returning `{"name":"deploylens","version":"<value>"}`; setting `app.version`, read from environment variable `APP_VERSION`, default `dev`.

- [ ] **Step 1: Add the failing test to `HttpTest`**

```java
    @Test
    void versionDefaultsToDev() throws Exception {
        var response = get("/api/version");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"name\":\"deploylens\",\"version\":\"dev\"}");
    }
```

- [ ] **Step 2: Run it and watch it fail**

Run: `cd backend && ./mvnw test`
Expected: FAIL, `expected: 200 but was: 404`

- [ ] **Step 3: Write the controller**

Look up: `@RestController`, `@GetMapping`, `@Value`, Java `record`, and the `${NAME:default}` syntax in properties files. Pass the version in through the constructor.

- [ ] **Step 4: Run the tests**

Expected: `Tests run: 4, Failures: 0`

- [ ] **Step 5: Break it.** Delete the `app.version` line, start the application, and explain the error. Put it back. Then run with `APP_VERSION=abc123` and curl the endpoint.

- [ ] **Step 6: Commit**

```bash
git add backend
git commit -m "feat: version endpoint"
```

---

### Task 3: Run it in a container with one command

**Idea:** an image is your application plus everything it needs, so it runs the same anywhere. A *multi-stage* build compiles in a large image and ships a small one. Docker caches each instruction, so an unchanged one is skipped. A *cache mount* also keeps downloaded libraries between builds on your machine.

**Files:**
- Create: `backend/Dockerfile`, `backend/.dockerignore`, `compose.yaml`

**Interfaces:**
- Produces: `docker compose up --build` serving port 8080; build argument `APP_VERSION` (default `dev`) that becomes the environment variable of the same name.

- [ ] **Step 1: Write the Dockerfile**

Requirements:
- Build stage `eclipse-temurin:25-jdk`, run stage `eclipse-temurin:25-jre`.
- In the build stage copy `.mvn`, `mvnw`, `pom.xml`, then `src`.
- Package with `./mvnw -B package -DskipTests` (CI runs the tests first), in a `RUN` with `--mount=type=cache,target=/root/.m2`.
- Run as user `1000`, expose 8080, start with `java -jar`.
- `ARG APP_VERSION=dev` and `ENV APP_VERSION=$APP_VERSION` in the run stage.

`.dockerignore` excludes `target`.

- [ ] **Step 2: Write `compose.yaml`** with one service, `app`, built from `./backend`, port `8080:8080`.

- [ ] **Step 3: Check**

Run: `docker compose up --build -d && sleep 10 && curl localhost:8080/api/version && docker compose exec app id -u`
Expected: the JSON with `"version":"dev"`, then `1000`. Finish with `docker compose down`.

- [ ] **Step 4: Break it.** Change one Java line and rebuild; note which steps say `CACHED` and how long the package step takes. Remove the cache mount, change another line, rebuild, compare, and put it back.

- [ ] **Step 5: Commit**

```bash
git add backend compose.yaml
git commit -m "feat: docker image and compose"
```

---

### Task 4: Automated checks on every push

**Idea:** CI runs your checks on a clean machine, so "works on my laptop" stops counting.

**Files:**
- Create: `.github/workflows/ci.yml`

**Interfaces:**
- Consumes: `backend/Dockerfile` and its `APP_VERSION` argument.

- [ ] **Step 1: Write the workflow**

Requirements:
- Runs on `push` and `pull_request`, on `ubuntu-latest`, with `permissions: contents: read`.
- `actions/checkout@v7`, then `actions/setup-java@v6` with distribution `temurin`, Java `25`, Maven cache.
- `./mvnw -B verify` in `backend/`.
- Then `docker build --build-arg APP_VERSION=${{ github.sha }} -t deploylens ./backend`. No publishing yet.

- [ ] **Step 2: Create an empty GitHub repository** (private is fine) on github.com, then push using the commands GitHub shows.

- [ ] **Step 3: Check**

Expected: a green run in the repository's Actions tab, with both the test and image steps.

- [ ] **Step 4: Break it.** On a new branch, make `versionDefaultsToDev` fail and push. Confirm the run is red and the image step did not run. Read the log, then delete the branch.

- [ ] **Step 5: Commit** (if not already pushed)

```bash
git add .github
git commit -m "ci: test and build image"
git push
```

---

## Done when

`docker compose up --build` serves both endpoints, CI is green, and you can explain in your own words: auto-configuration, dependency injection, why the Dockerfile has two stages, and what CI protects against.
