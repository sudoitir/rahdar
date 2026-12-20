package io.github.sudoitir.rahdar.feature.transfer.web;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.transfer.TransferService;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.web.ApiExceptionHandler;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** A body that leaves out a primitive is answered with that field's name, under the application's own JSON mapper. */
class TransferExecuteBodyTest {

    @Test
    void anExecuteBodyWithoutOverrideNamesTheField() throws Exception {
        AtomicReference<JsonMapper> mapper = new AtomicReference<>();
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> mapper.set(context.getBean(JsonMapper.class)));
        MockMvc mvc = standaloneSetup(new TransferController(
                        mock(TransferService.class), mock(HeavyRequests.class), mock(ActorResolver.class)))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper.get()))
                .build();

        mvc.perform(post("/clusters/" + UUID.randomUUID() + "/transfers/runs/" + UUID.randomUUID() + "/execute")
                        .contentType("application/json")
                        .content("{\"planHash\":\"h\",\"acknowledged\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("override"))
                .andExpect(jsonPath("$.detail").value(containsString("'override'")));
    }
}
