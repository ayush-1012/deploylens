package com.deploylens.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Sends account emails in the background, so response time never reveals whether an address exists. */
@Component
class Mailer {

    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    private final JavaMailSender sender;
    private final String from;
    private final String baseUrl;

    Mailer(JavaMailSender sender, @Value("${app.mail.from}") String from, @Value("${app.base-url}") String baseUrl) {
        this.sender = sender;
        this.from = from;
        this.baseUrl = baseUrl;
    }

    /** Links are built from configuration, never from the request's Host header. */
    void send(String to, String subject, String text, String path) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text + "\n\n" + baseUrl + "/#/" + path + "\n");
        Thread.ofVirtual().start(() -> {
            try {
                sender.send(message);
            } catch (RuntimeException e) {
                log.error("Could not send email: {}", subject, e);
            }
        });
    }
}
