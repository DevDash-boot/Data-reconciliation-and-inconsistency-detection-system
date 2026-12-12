package com.example.recon.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableAsync;

/** recon.notify.channel 로 채널을 고른다. 설정이 모자라면 로그 채널로 대신한다. */
@Slf4j
@Configuration
@EnableAsync   // 알림은 Job 응답과 분리해서 보낸다 (#82)
public class NotificationConfig {

    @Bean
    Notifier notifier(@Value("${recon.notify.channel:log}") String channel,
                      @Value("${recon.notify.slack.webhook-url:}") String webhookUrl,
                      @Value("${recon.notify.mail.from:}") String from,
                      @Value("${recon.notify.mail.to:}") String[] to,
                      ObjectProvider<JavaMailSender> mailSender) {
        switch (channel.trim().toLowerCase()) {
            case "slack" -> {
                if (!webhookUrl.isBlank()) {
                    return new SlackNotifier(webhookUrl);
                }
                log.warn("NOTIFY_CHANNEL=slack 이지만 SLACK_WEBHOOK_URL 이 없어 로그로만 알립니다");
            }
            case "mail" -> {
                JavaMailSender sender = mailSender.getIfAvailable();
                if (sender != null && to.length > 0) {
                    return new MailNotifier(sender, from, to);
                }
                log.warn("NOTIFY_CHANNEL=mail 이지만 spring.mail.host 또는 NOTIFY_MAIL_TO 가 없어 로그로만 알립니다");
            }
            case "log" -> {
            }
            default -> log.warn("알 수 없는 NOTIFY_CHANNEL={} (log, slack, mail). 로그로만 알립니다", channel);
        }
        return new LogNotifier();
    }
}
