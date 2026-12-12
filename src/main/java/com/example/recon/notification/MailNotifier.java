package com.example.recon.notification;

import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

public class MailNotifier implements Notifier {

    private final JavaMailSender sender;
    private final String from;
    private final String[] to;

    public MailNotifier(JavaMailSender sender, String from, String[] to) {
        this.sender = sender;
        this.from = from;
        this.to = to;
    }

    @Override
    public String channel() {
        return "mail";
    }

    @Override
    public void send(String message) {
        SimpleMailMessage mail = new SimpleMailMessage();
        if (!from.isBlank()) {
            mail.setFrom(from);
        }
        mail.setTo(to);
        mail.setSubject("[Recon] 알림");
        mail.setText(message);
        sender.send(mail);
    }
}
