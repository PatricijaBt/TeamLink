package com.fabula.api.mail;

import com.fabula.api.config.AppProperties;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Sends plain-text system emails over SMTP. A failed send is logged and does not fail the request. */
@Component
public class Mailer {
    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    public record Mail(String to, String subject, String text) {}

    /** Every mail handed to the mailer (used by tests and for debugging). */
    public final List<Mail> outbox = new CopyOnWriteArrayList<>();

    private final JavaMailSender sender;
    private final AppProperties props;
    private final boolean enabled;

    public Mailer(JavaMailSender sender, AppProperties props, @Value("${fabula.mail-enabled:true}") boolean enabled) {
        this.sender = sender;
        this.props = props;
        this.enabled = enabled;
    }

    public boolean send(String to, String subject, String text) {
        outbox.add(new Mail(to, subject, text));
        if (!enabled) return true;
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(props.mailFrom());
            m.setTo(to);
            m.setSubject(subject);
            m.setText(text);
            sender.send(m);
            return true;
        } catch (Exception e) {
            log.error("Failed to send email to {}", to, e);
            return false;
        }
    }
}
