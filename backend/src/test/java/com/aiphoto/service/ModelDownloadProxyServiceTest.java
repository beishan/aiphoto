package com.aiphoto.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aiphoto.entity.CrawlerNodeGroup;
import com.aiphoto.entity.CrawlerProxy;
import com.aiphoto.entity.CrawlerSetting;
import com.aiphoto.repository.CrawlerExecutorRepository;
import com.aiphoto.repository.CrawlerNodeGroupRepository;
import com.aiphoto.repository.CrawlerProxyRepository;
import com.aiphoto.repository.CrawlerSettingRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ModelDownloadProxyServiceTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "first")
    void retriesOnlyInAutomaticMode(String fixedNode) throws Exception {
        var settings = mock(CrawlerSettingRepository.class);
        var proxies = mock(CrawlerProxyRepository.class);
        var groups = mock(CrawlerNodeGroupRepository.class);
        var setting = new CrawlerSetting();
        setting.setModelDownloadProxyId(2L);
        setting.setModelDownloadNodeGroupId(3L);
        setting.setModelDownloadNode(fixedNode);
        when(settings.findById(1L)).thenReturn(Optional.of(setting));
        var proxy = new CrawlerProxy();
        proxy.setId(2L);
        proxy.setProxyType("MIHOMO");
        when(proxies.findById(2L)).thenReturn(Optional.of(proxy));
        var group = new CrawlerNodeGroup();
        group.setProxyId(2L);
        group.setHost("localhost");
        group.setPort(7890);
        group.setNodesJson("[\"first\",\"second\"]");
        when(groups.findById(3L)).thenReturn(Optional.of(group));

        var service = new ModelDownloadProxyService(settings, proxies, mock(CrawlerSecretService.class),
                groups, mock(CrawlerExecutorRepository.class), mock(MihomoApiClient.class), new ObjectMapper());
        var attempted = new ArrayList<String>();
        var events = new ArrayList<ModelDownloadProxyService.NodeEvent>();
        ModelDownloadProxyService.Transfer transfer = (client, node) -> {
            attempted.add(node);
            if ("first".equals(node)) {
                throw new ModelDownloadService.RetryableDownloadException("connect timed out", null);
            }
            return 42;
        };
        if (fixedNode == null) {
            assertEquals(42L, service.download(null, events::add, transfer));
            assertEquals(List.of("first", "second"), attempted);
            assertEquals(List.of("SELECTING", "SELECTED", "FAILED", "SELECTING", "SELECTED"),
                    events.stream().map(ModelDownloadProxyService.NodeEvent::status).toList());
        } else {
            assertThrows(IOException.class, () -> service.download(null, events::add, transfer));
            assertEquals(List.of("first"), attempted);
        }
    }
}
