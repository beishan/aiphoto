package com.aiphoto.service;

import com.aiphoto.entity.CrawlerProxy;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.http.HttpClient;

final class SystemProxyHttpClient {
    private SystemProxyHttpClient() {}

    static HttpClient.Builder configureProxy(HttpClient.Builder builder,
            CrawlerProxy proxy, CrawlerSecretService secrets) {
        return configureProxy(builder, proxy, secrets, proxy.getHost(), proxy.getPort());
    }

    static HttpClient.Builder configureProxy(HttpClient.Builder builder,
            CrawlerProxy proxy, CrawlerSecretService secrets, String host, int port) {
        builder.proxy(ProxySelector.of(new InetSocketAddress(host, port)));
        if (proxy.getUsername() != null && !proxy.getUsername().isBlank()) {
            builder.authenticator(new Authenticator() {
                protected PasswordAuthentication getPasswordAuthentication() {
                    if (getRequestorType() != RequestorType.PROXY
                            || !host.equalsIgnoreCase(getRequestingHost())
                            || port != getRequestingPort()) return null;
                    String password = secrets.decrypt(proxy.getPasswordCiphertext());
                    return new PasswordAuthentication(proxy.getUsername(), password == null ? new char[0] : password.toCharArray());
                }
            });
        }
        return builder;
    }

}
