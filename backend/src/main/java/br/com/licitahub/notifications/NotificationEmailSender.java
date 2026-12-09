package br.com.licitahub.notifications;

import jakarta.mail.MessagingException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

@Component
class NotificationEmailSender {
    record Failure(String code, boolean permanent) { }
    private final JavaMailSender mail;
    private final OutboxCrypto crypto;
    private final java.util.List<NotificationEligibility> eligibilities;
    private final String origin;
    private final String from;

    NotificationEmailSender(JavaMailSender mail, OutboxCrypto crypto, java.util.List<NotificationEligibility> eligibilities,
            @Value("${licitahub.auth.frontend-origin}") String origin,
            @Value("${licitahub.auth.mail-from}") String from) {
        var uri = URI.create(origin);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !uri.getPath().isEmpty()) {
            throw new IllegalStateException("Configure a canonical frontend origin");
        }
        this.mail = mail;
        this.crypto = crypto;
        this.eligibilities = eligibilities;
        this.origin = origin;
        this.from = from;
    }

    boolean send(NotificationOutboxStore.Event event) {
        var payload = crypto.decrypt(event.id(), event.type(), event.referenceId(), event.payload());
        String subject;
        String title;
        String body;
        String action = null;
        String actionLabel = "Confirmar e-mail";
        String code = null;
        switch (event.type()) {
            case "EMAIL_VERIFICATION", "EMAIL_VERIFICATION_RESENT" -> {
                subject = "Confirme seu e-mail no LicitaHub";
                title = "Ative sua conta LicitaHub";
                body = "Confirme o endereço de e-mail para concluir seu cadastro.";
                action = origin + "/verificar-email#" + payload.secret();
            }
            case "PASSWORD_RECOVERY_OTP" -> {
                subject = "Código para redefinir sua senha no LicitaHub";
                title = "Seu código de recuperação";
                body = "Use este código para continuar. Ele expira em cinco minutos e pode ser usado uma única vez.";
                code = payload.secret();
            }
            case "PASSWORD_CHANGED" -> {
                subject = "Senha alterada no LicitaHub";
                title = "Sua senha foi alterada";
                body = "A senha da sua conta foi alterada. Se você não reconhece essa ação, recupere o acesso imediatamente.";
            }
            case "BUSINESS_INVITATION" -> {
                subject = "Convite para a empresa " + payload.context() + " no LicitaHub";
                title = "Você foi convidado para uma empresa";
                body = "Sua conta foi convidada para participar de " + payload.context() + ". Entre no LicitaHub para aceitar o convite.";
                action = origin + "/aceitar-convite#" + payload.secret();
                actionLabel = "Revisar convite";
            }
            case "MONITORING_MATCH" -> {
                subject = "Nova licitação compatível no LicitaHub";
                title = "Nova contratação compatível";
                body = payload.context() + " — consulte o resultado no painel de monitoramento. Controle PNCP: " + payload.secret();
                action = origin + "/monitoramento";
                actionLabel = "Ver monitoramento";
            }
            case "MONITORING_DIGEST" -> {
                subject = "Resumo de licitações compatíveis no LicitaHub";
                title = "Resumo do seu monitoramento";
                body = payload.context();
                action = origin + "/monitoramento";
                actionLabel = "Ver monitoramento";
            }
            case "DOCUMENT_EXPIRY" -> {
                subject = "Documento próximo do vencimento no LicitaHub";
                title = "Revise a validade do documento";
                body = payload.context();
                action = origin + "/documentos";
                actionLabel = "Abrir documentos";
            }
            case "CONTRACT_ALERT" -> {
                subject = "Alerta contratual no LicitaHub";
                String[] parts = (payload.context() == null ? "Acompanhe uma obrigação contratual." : payload.context()).split("\\n", 2);
                title = parts[0];
                body = parts.length > 1 ? parts[1] : "Acesse os contratos para consultar os detalhes.";
                action = origin + "/contratos";
                actionLabel = "Abrir contratos";
            }
            case "AGENDA_TASK_REMINDER" -> {
                subject = "Lembrete de tarefa no LicitaHub";
                String[] parts = (payload.context() == null ? "Você tem uma tarefa próxima." : payload.context()).split("\\n", 2);
                title = parts[0];
                body = parts.length > 1 ? parts[1] : "Acesse sua agenda para consultar os detalhes.";
                action = origin + "/agenda";
                actionLabel = "Abrir agenda";
            }
            default -> throw new PermanentNotificationException("UNKNOWN_EVENT_TYPE");
        }
        String text = "Olá!\n\n" + body + "\n\n" + (code != null ? code + "\n\n" : action != null ? action + "\n\n" : "")
                + "Se você não solicitou esta ação, ignore esta mensagem.";
        try {
            var message = mail.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(payload.email());
            helper.setSubject(subject);
            helper.setText(text, template(title, body, action, actionLabel, code));
            return eligibilities.stream().filter(candidate -> candidate.supports(event.type())).findFirst()
                    .orElseThrow(() -> new PermanentNotificationException("UNKNOWN_EVENT_TYPE"))
                    .deliverIfCurrent(event.type(), event.userId(), event.referenceId(),
                            event.expiresAt().toInstant(), () -> mail.send(message));
        } catch (MessagingException exception) {
            throw new PermanentNotificationException("MESSAGE_PREPARATION_FAILED");
        }
    }

    Failure classify(RuntimeException exception) {
        if (exception instanceof PermanentNotificationException || exception instanceof MailAuthenticationException
                || exception instanceof MailParseException || exception instanceof MailPreparationException) {
            return new Failure("SMTP_PERMANENT_FAILURE", true);
        }
        if (exception instanceof org.springframework.mail.MailSendException sendFailure) {
            for (Exception failed : sendFailure.getFailedMessages().values()) {
                Integer status = smtpStatus(failed);
                if (status != null) return status >= 400 && status < 500
                        ? new Failure("SMTP_TEMPORARY_FAILURE", false)
                        : new Failure("SMTP_PERMANENT_FAILURE", true);
            }
        }
        return new Failure("SMTP_TEMPORARY_FAILURE", false);
    }

    private static Integer smtpStatus(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        while (current != null && visited.add(current)) {
            if (current instanceof org.eclipse.angus.mail.smtp.SMTPAddressFailedException address) {
                return address.getReturnCode();
            }
            if (current instanceof org.eclipse.angus.mail.smtp.SMTPSendFailedException send) {
                return send.getReturnCode();
            }
            if (current instanceof jakarta.mail.MessagingException messaging && messaging.getNextException() != null) {
                current = messaging.getNextException();
            } else {
                current = current.getCause();
            }
        }
        return null;
    }

    private static String template(String title, String body, String action, String actionLabel, String code) {
        String actionHtml = code != null
                ? "<div style=\"margin:28px 0;padding:18px;background:#f0f6f8;border-radius:10px;font:700 32px Arial,sans-serif;letter-spacing:12px;text-align:center;color:#102841\">" + escape(code) + "</div>"
                : action != null ? "<p style=\"margin:28px 0\"><a style=\"display:inline-block;padding:13px 22px;background:#17516f;color:#fff;text-decoration:none;border-radius:6px;font-weight:700\" href=\"" + escape(action) + "\">" + escape(actionLabel) + "</a></p>" : "";
        return "<!doctype html><html lang=\"pt-BR\"><body style=\"margin:0;background:#f4f7f9;padding:32px 12px;font-family:Arial,sans-serif;color:#20384b\"><table role=\"presentation\" width=\"100%\"><tr><td align=\"center\"><table role=\"presentation\" width=\"100%\" style=\"max-width:560px;background:#fff;border:1px solid #dbe3ea;border-radius:12px\"><tr><td style=\"padding:32px\"><p style=\"color:#14706a;font-size:12px;letter-spacing:2px;font-weight:700\">LICITAHUB / CONTA</p><h1 style=\"font-size:25px;color:#102841\">" + escape(title) + "</h1><p style=\"line-height:1.6\">" + escape(body) + "</p>" + actionHtml + "<p style=\"font-size:13px;color:#526676\">Se você não solicitou esta ação, ignore esta mensagem.</p><p style=\"font-size:12px;color:#71808c\">LicitaHub · Gestão de contratações públicas</p></td></tr></table></td></tr></table></body></html>";
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    static class PermanentNotificationException extends RuntimeException {
        PermanentNotificationException(String safeCode) { super(safeCode); }
    }
}
