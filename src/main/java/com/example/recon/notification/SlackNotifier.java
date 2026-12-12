package com.example.recon.notification;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

/** Slack Incoming Webhook. webhook URL 은 비밀값이므로 로그에 남기지 않는다. */
public class SlackNotifier implements Notifier {

    private final RestClient client;
    private final String webhookUrl;

    public SlackNotifier(String webhookUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.client = RestClient.builder().requestFactory(factory).build();
        this.webhookUrl = webhookUrl;
    }

    @Override
    public String channel() {
        return "slack";
    }

    @Override
    public void send(String message) {
        client.post().uri(java.net.URI.create(webhookUrl))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("text", message))
                .retrieve()
                .toBodilessEntity();
    }
}
