package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.LogPlan;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/**
 * A rolling upgrade can hand a plan previewed by a new replica to an old one: the application's mapper must ignore a
 * property it does not know, and a plan with no name-derived origin must be written without the new fields.
 */
class LogPlanJsonTest extends PostgresIntegrationTest {

    @Autowired
    ObjectMapper mapper;

    private static final String OLD_PLAN = """
            {"purpose":"REDRIVE","source":"kafka.topic/orders.dlt","targetClusterId":null,"targetTopic":null,
            "keepPartitions":false,"rule":"BY_KEY","ruleWords":"","selection":null,"spans":[],"targets":[],
            "unresolved":0,"mappingOrigin":null,"wholeRange":true,"targetEndBefore":{}}""";

    @Test
    void theApplicationsMapperIgnoresAPropertyAnOlderPlanDoesNotHave() {
        LogPlan plan = mapper.readValue(
                OLD_PLAN.replace("\"wholeRange\"", "\"nameOrigin\":\"kafka.topic/x\",\"wholeRange\""), LogPlan.class);

        assertThat(plan.nameOrigin()).isEqualTo("kafka.topic/x");
        assertThat(mapper.readValue(OLD_PLAN, LogPlan.class).nameOrigin()).isNull();
    }

    @Test
    void aPlanWithoutANameDerivedOriginIsWrittenWithoutTheNewFields() {
        LogPlan plan = mapper.readValue(OLD_PLAN, LogPlan.class);

        assertThat(mapper.writeValueAsString(plan)).doesNotContain("nameOrigin").doesNotContain("nameRule");
    }

    @Test
    void anUnknownPropertyIsIgnoredByTheMapperTheReplicasUse() {
        LogPlan plan = mapper.readValue(
                OLD_PLAN.replace("\"unresolved\"", "\"somethingNew\":1,\"unresolved\""), LogPlan.class);

        assertThat(plan.source()).isEqualTo("kafka.topic/orders.dlt");
    }
}
