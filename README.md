# wa-task-monitor

Last reviewed on: **15/04/2025**

[![Build Status](https://travis-ci.org/hmcts/wa-task-monitor.svg?branch=master)](https://travis-ci.org/hmcts/wa-task-monitor)

## Contents

- [Purpose](#purpose)
- [Prerequisites](#prerequisites)
- [Building and deploying the application](#building-and-deploying-the-application)
- [Running the application](#running-the-application)
- [Running contract or Pact tests](#running-contract-or-pact-tests)
- [Using Docker](#using-docker)
- [Alternative script to run application](#alternative-script-to-run-application)
- [License](#license)

## Purpose

Task Monitor runs jobs requested through `POST /monitor/tasks/jobs`. Camunda handles routine task initiation.
After it commits a new task, Camunda sends the initiation request directly to Task Management.

```mermaid
sequenceDiagram
    participant C as Camunda
    participant T as Task Management
    C->>C: Commit the new task
    C->>T: POST /task/{task-id}/initiation
```

The scheduled `TASK_INITIATION_FAILURES` job retries tasks whose task-local `cftTaskState` is still
`unconfigured` after the retry delay (2 minutes by default). When the time limit is enabled, the job
retries tasks within that window (120 minutes by default) and reports older unconfigured tasks.
It also reports tasks whose retry fails.

```mermaid
sequenceDiagram
    participant B as Batch runner
    participant M as Task Monitor
    participant C as Camunda
    participant T as Task Management
    B->>M: Run TASK_INITIATION_FAILURES
    M->>C: Find stale unconfigured tasks
    loop Each eligible task
        M->>C: Read current task variables
        M->>T: POST /task/{task-id}/initiation
    end
    opt Time limit enabled
        M->>C: Find overdue unconfigured tasks
    end
    M->>M: Log failed retries and overdue tasks
```

## Prerequisites

Ensure the following tools and dependencies are installed:

- **Java**: Version 11 or higher
- **Gradle**: Included via the `./gradlew` wrapper
- **Docker**: For containerization and running services
- **Minikube**: For local Kubernetes environment
- **Camunda REST API**: Accessible for task queries
- **wa-task-management-service**: Running and accessible

## Building and deploying the application

### Building the application

The project uses [Gradle](https://gradle.org) as a build tool. It already contains
`./gradlew` wrapper script, so there's no need to install gradle.

To build the project execute the following command:

```bash
  ./gradlew build
```

### Running the application

#### Prerequisite

* Minikube environment needs to up and running

```bash
./gradlew bootRun
```

#### Run Functional tests

Make sure `wa-workflow-api` and `wa_task_management_api` services are running, then execute:

    ./gradlew functional

#### Verify initiation in AAT before promotion

Once the legacy caller has stopped in AAT and the candidate Monitor version is deployed there,
run these functional checks against AAT. Record both results before promoting the change.

- In `camunda-bpm`, run `TaskInitiationOnCreateFunctionalTest.should_initiate_task_when_task_committed_successfully`
  with immediate initiation enabled. Verify that the test runs and the new task becomes `unassigned` before the retry delay.
- In `wa-task-monitor`, run `MonitorTaskJobControllerForTaskInitiationFailuresJobTest`. It creates a task with a
  missing case, checks that it is still `unconfigured` at retry age, corrects its case reference and runs
  `TASK_INITIATION_FAILURES`. It verifies that Task Management returns the same task as `unassigned` on the correct case.

### Running contract or pact tests:

You can run contract or pact tests as follows:

```bash
./gradlew contract
```

For example, to run the CCD consumer Pact tests for `wa_task_monitor` and `ccdDataStoreAPI_Cases` can be run with:

```bash
./gradlew contract --tests 'uk.gov.hmcts.reform.wataskmonitor.consumer.ccd.*'
```

To publish those tests to a local Pact Broker on `localhost:9292`, use the existing broker and branch variables:

- Start the Pact Broker using Docker Compose:

```bash
docker-compose -f docker-pactbroker-compose.yml up
```

- Run and publish the consumer Pacts using the `Dev` branch/tag:

```bash
PACT_BROKER_FULL_URL=http://localhost:9292 \
PACT_BRANCH_NAME=Dev \
./gradlew runAndPublishConsumerPactTests \
  --tests 'uk.gov.hmcts.reform.wataskmonitor.consumer.ccd.*'
```

The generated Pact files are written to `pacts/` and published as:

```
Consumer: wa_task_monitor
Provider: ccdDataStoreAPI_Cases
Broker:   http://localhost:9292
Branch:   Dev
```

#### Using docker

- Create the image of the application by executing the following command:

```bash
  ./gradlew assemble
```

- Create docker image:

```bash
  docker-compose build
```

Run the distribution (created in `build/install/wa-task-monitor` directory)
by executing the following command:

```bash
  docker-compose up
```

This will start the API container exposing the application's port
(set to `8077` in this template app).

In order to test if the application is up, you can call its health endpoint:

```bash
  curl http://localhost:8077/health
```

You should get a response similar to this:

```
  {"status":"UP","diskSpace":{"status":"UP","total":249644974080,"free":137188298752,"threshold":10485760}}
```

#### Alternative script to run application

To skip all the setting up and building, just execute the following command:

```bash
./bin/run-in-docker.sh
```

For more information:

```bash
./bin/run-in-docker.sh -h
```

Script includes bare minimum environment variables necessary to start api instance. Whenever any variable is changed or
any other script regarding docker image/container build, the suggested way to ensure all is cleaned up properly is by
this command:

```bash
docker-compose rm
```

It clears stopped containers correctly. Might consider removing clutter of images too, especially the ones fiddled with:

```bash
docker images

docker image rm <image-id>
```

There is no need to remove postgres and java or similar core images.

## License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details
