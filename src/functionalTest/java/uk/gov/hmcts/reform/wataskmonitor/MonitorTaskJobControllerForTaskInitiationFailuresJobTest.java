package uk.gov.hmcts.reform.wataskmonitor;

import io.restassured.http.Headers;
import io.restassured.path.json.JsonPath;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import uk.gov.hmcts.reform.wataskmonitor.domain.camunda.CamundaTask;
import uk.gov.hmcts.reform.wataskmonitor.domain.taskmonitor.JobName;
import uk.gov.hmcts.reform.wataskmonitor.domain.taskmonitor.request.JobDetails;
import uk.gov.hmcts.reform.wataskmonitor.domain.taskmonitor.request.MonitorTaskJobRequest;
import uk.gov.hmcts.reform.wataskmonitor.entities.TestAuthenticationCredentials;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static net.serenitybdd.rest.SerenityRest.given;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;
import static uk.gov.hmcts.reform.wataskmonitor.config.SecurityConfiguration.SERVICE_AUTHORIZATION;
import static uk.gov.hmcts.reform.wataskmonitor.controllers.MonitorTaskJobControllerUtility.expectedResponse;
import static uk.gov.hmcts.reform.wataskmonitor.entities.camunda.CamundaValue.stringValue;

@SuppressWarnings({"PMD.JUnitTestsShouldIncludeAssert", "PMD.LawOfDemeter"})
public class MonitorTaskJobControllerForTaskInitiationFailuresJobTest extends SpringBootFunctionalBaseTest {

    @Value("${job.initiation.failure-retry-delay-minutes:2}")
    private long failureRetryDelayMinutes;

    private List<String> caseIds;
    private TestAuthenticationCredentials caseworkerCredentials;

    @Before
    public void setUp() {
        caseworkerCredentials = authorizationProvider.getNewTribunalCaseworker("wa-ft-test-r2-");
        caseIds = new ArrayList<>();
    }

    @After
    public void cleanUp() {
        if (caseworkerCredentials != null) {
            common.clearAllRoleAssignments(caseworkerCredentials.getHeaders());
            authorizationProvider.deleteAccount(caseworkerCredentials.getAccount().getUsername());
            common.cleanUpTask(caseworkerCredentials.getHeaders(), caseIds);
        }
    }

    @Test
    public void should_initiate_unconfigured_task_when_task_initiation_failures_job_runs() {
        Headers headers = caseworkerCredentials.getHeaders();
        common.setupOrganisationalRoleAssignment(headers);
        String caseId = given.createCcdCase();
        // A 17-digit reference cannot identify a CCD case. Camunda's on-create request uses this reference.
        String missingCaseId = caseId + "0";
        caseIds.add(missingCaseId);
        caseIds.add(caseId);
        CamundaTask task = given.createTaskWithCaseId(missingCaseId)
            .retrieveTaskWithProcessVariableFilter("caseId", missingCaseId).get(0);

        Duration pickupDelay = Duration.ofMinutes(failureRetryDelayMinutes).plusSeconds(1);
        await("Task is still unconfigured at retry age")
            .pollInSameThread()
            .pollDelay(pickupDelay)
            .atMost(pickupDelay.plusMinutes(1))
            .untilAsserted(() -> assertEquals("unconfigured",
                common.getTaskVariables(headers, task.getId()).get("cftTaskState").getValue()));

        // Recovery reads the current variables from Camunda, including the corrected case reference.
        camundaApiActions.post(
            "process-instance/" + task.getProcessInstanceId() + "/variables",
            Map.of("modifications", Map.of("caseId", stringValue(caseId))),
            authorizationProvider.getServiceAuthorizationHeader()
        ).then().statusCode(HttpStatus.NO_CONTENT.value());

        given()
            .contentType(APPLICATION_JSON_VALUE)
            .header(SERVICE_AUTHORIZATION, serviceToken)
            .body(TestUtility.asJsonString(new MonitorTaskJobRequest(new JobDetails(JobName.TASK_INITIATION_FAILURES))))
            .when()
            .post("/monitor/tasks/jobs")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body(is(expectedResponse.apply(JobName.TASK_INITIATION_FAILURES.name())));

        await("Recovered task " + task.getId())
            .pollInSameThread()
            .pollInterval(Duration.ofSeconds(5))
            .atMost(Duration.ofMinutes(1))
            .untilAsserted(() -> {
                JsonPath taskManagementResponse = common.getTaskFromTaskManagementApi(headers, task.getId());
                assertEquals(task.getId(), taskManagementResponse.getString("task.id"));
                assertEquals(caseId, taskManagementResponse.getString("task.case_id"));
                assertEquals("unassigned", taskManagementResponse.getString("task.task_state"));
            });
    }
}
