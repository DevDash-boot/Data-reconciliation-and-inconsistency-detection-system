package com.example.recon.notification;

/** 알림 채널 (#82). 전송에 실패하면 예외를 던진다. */
public interface Notifier {

    String channel();

    void send(String message);
}
