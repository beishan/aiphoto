package com.aiphoto.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

class ModelMemoryTest {
    @Test
    void validatesTimeoutAndForwardsMemoryOperations() throws Exception {
        var client = new RestTemplate();
        var server = MockRestServiceServer.bindTo(client).build();
        var service = new ModelManagementService(client);
        ReflectionTestUtils.setField(service, "aiServiceUrl", "http://ai");
        server.expect(requestTo("http://ai/ai/models/idle-release"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"minutes\":0}"))
                .andRespond(withSuccess("{\"idleReleaseMinutes\":0}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://ai/ai/models/release-gpu"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"busy\":true}", MediaType.APPLICATION_JSON));

        assertThatIllegalArgumentException().isThrownBy(() -> service.configureIdleRelease(null));
        assertThatIllegalArgumentException().isThrownBy(() -> service.configureIdleRelease(2));
        assertThat(service.configureIdleRelease(0)).containsEntry("idleReleaseMinutes", 0);
        assertThat(service.releaseGpu()).containsEntry("busy", true);
        server.verify();
    }
}
