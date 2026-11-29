package com.aiphoto.service;

import com.aiphoto.entity.CrawlerNodeGroup;
import com.aiphoto.entity.CrawlerProxy;
import com.aiphoto.entity.CrawlerSetting;
import com.aiphoto.repository.CrawlerExecutorRepository;
import com.aiphoto.repository.CrawlerNodeGroupRepository;
import com.aiphoto.repository.CrawlerProxyRepository;
import com.aiphoto.repository.CrawlerSettingRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ModelDownloadProxyService {
    private final CrawlerSettingRepository settings;
    private final CrawlerProxyRepository proxies;
    private final CrawlerSecretService secrets;
    private final CrawlerNodeGroupRepository groups;
    private final CrawlerExecutorRepository executors;
    private final MihomoApiClient mihomo;
    private final ObjectMapper mapper;
    private final ReentrantLock mihomoDownload = new ReentrantLock(true);

    public Configuration getConfiguration() {
        var options = proxies.findByEnabledTrueOrderByPriorityAscIdAsc().stream()
                .map(proxy -> new Option(proxy.getId(), proxy.getName(), proxy.getProxyType(),
                        proxy.getHost(), proxy.getPort()))
                .toList();
        var setting = currentSettings();
        return new Configuration(setting.getModelDownloadProxyId(), setting.getModelDownloadNodeGroupId(),
                setting.getModelDownloadNode(), options);
    }

    @Transactional
    public void select(Long proxyId, Long groupId, String node) {
        if (proxyId != null) {
            var proxy = requireEnabled(proxyId);
            if ("MIHOMO".equals(proxy.getProxyType()) && groupId != null) {
                var group = requireGroup(proxy, groupId);
                if (node != null && !nodes(group).contains(node)) {
                    throw new IllegalArgumentException("指定节点不在该节点组中");
                }
            } else if (groupId != null || node != null) {
                throw new IllegalArgumentException("请选择 Mihomo 节点组");
            }
        } else if (groupId != null || node != null) {
            throw new IllegalArgumentException("请选择 Mihomo 代理");
        }
        var setting = currentSettings();
        setting.setModelDownloadProxyId(proxyId);
        setting.setModelDownloadNodeGroupId(groupId);
        setting.setModelDownloadNode(node);
        settings.save(setting);
    }

    @FunctionalInterface
    interface Transfer {
        long download(HttpClient client, String node) throws Exception;
    }

    record NodeEvent(String node, String status, String message) {}

    long download(HttpClient fallback, Consumer<NodeEvent> onNodeEvent, Transfer transfer) throws Exception {
        var config = currentSettings();
        if (config.getModelDownloadProxyId() == null) return transfer.download(fallback, null);
        var proxy = requireEnabled(config.getModelDownloadProxyId());
        if (!"MIHOMO".equals(proxy.getProxyType()) || config.getModelDownloadNodeGroupId() == null) {
            try (var client = httpClient(proxy, proxy.getHost(), proxy.getPort())) {
                return transfer.download(client, null);
            }
        }
        mihomoDownload.lockInterruptibly();
        try {
            var group = requireGroup(proxy, config.getModelDownloadNodeGroupId());
            var candidates = nodes(group);
            String fixed = config.getModelDownloadNode();
            if (fixed != null) {
                if (!candidates.contains(fixed)) throw new IOException("指定节点已从节点组移除");
                candidates = List.of(fixed);
            }
            Exception lastError = null;
            String secret = secrets.decrypt(proxy.getSecretCiphertext());
            for (String node : candidates) {
                onNodeEvent.accept(new NodeEvent(node, "SELECTING", null));
                try {
                    mihomo.select(proxy.getControllerUrl(), secret, group.getControlGroup(), node);
                } catch (InterruptedException exception) {
                    throw exception;
                } catch (Exception exception) {
                    lastError = exception;
                    onNodeEvent.accept(new NodeEvent(node, "FAILED", exception.getMessage()));
                    continue;
                }
                onNodeEvent.accept(new NodeEvent(node, "SELECTED", null));
                try (var client = httpClient(proxy, group.getHost(), group.getPort())) {
                    return transfer.download(client, node);
                } catch (ModelDownloadService.RetryableDownloadException exception) {
                    lastError = exception;
                    onNodeEvent.accept(new NodeEvent(node, "FAILED", exception.getMessage()));
                }
            }
            throw new IOException("Mihomo 节点尝试失败（" + candidates.size() + " 个）："
                    + (lastError == null ? "节点组为空" : lastError.getMessage()), lastError);
        } finally {
            mihomoDownload.unlock();
        }
    }

    private HttpClient httpClient(CrawlerProxy proxy, String host, int port) {
        return SystemProxyHttpClient.configureProxy(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL),
                proxy, secrets, host, port).build();
    }

    private CrawlerNodeGroup requireGroup(CrawlerProxy proxy, Long id) {
        var group = groups.findById(id).filter(value -> Objects.equals(value.getProxyId(), proxy.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Mihomo 节点组不存在或不属于该代理"));
        boolean shared = executors.findAllByOrderByIdAsc().stream().anyMatch(executor ->
                "MIHOMO".equals(executor.getProxyMode()) && Objects.equals(proxy.getId(), executor.getProxyId())
                        && Objects.equals(group.getControlGroup(), executor.getProxyGroup()));
        if (shared) throw new IllegalArgumentException("请选择模型下载专用节点组，该 Selector 已被采集执行器引用");
        return group;
    }

    private List<String> nodes(CrawlerNodeGroup group) {
        try {
            return mapper.readValue(group.getNodesJson(), new TypeReference<List<String>>() {});
        } catch (IOException exception) {
            throw new IllegalArgumentException("Mihomo 节点组配置无效", exception);
        }
    }

    private CrawlerSetting currentSettings() {
        return settings.findById(1L).orElseGet(CrawlerSetting::new);
    }

    private CrawlerProxy requireEnabled(Long proxyId) {
        return proxies.findById(proxyId).filter(proxy -> Boolean.TRUE.equals(proxy.getEnabled()))
                .orElseThrow(() -> new IllegalArgumentException("模型下载代理不可用，请选择已启用的系统代理"));
    }

    public record Option(Long id, String name, String type, String host, int port) {}
    public record Configuration(Long proxyId, Long nodeGroupId, String node, List<Option> options) {}
}
