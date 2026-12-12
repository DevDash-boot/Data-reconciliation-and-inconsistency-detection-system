package com.example.recon.notification;

import lombok.extern.slf4j.Slf4j;

/** 기본 채널: 로그로만 남긴다 */
@Slf4j
public class LogNotifier implements Notifier {

    @Override
    public String channel() {
        return "log";
    }

    @Override
    public void send(String message) {
        log.warn("[알림] {}", message);
    }
}
