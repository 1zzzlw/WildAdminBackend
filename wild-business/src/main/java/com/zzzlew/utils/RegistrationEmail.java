package com.zzzlew.utils;

import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class RegistrationEmail {
    private static final String ENCODING = StandardCharsets.UTF_8.name();
    private static final ClassPathResource TEMPLATE = new ClassPathResource("mail/registration.html");
    private static final ClassPathResource LOGO = new ClassPathResource("mail/wild-logo.png");

    private RegistrationEmail() {
    }

    public static void prepare(MimeMessage message, String from, String recipient, String code, long validitySeconds)
            throws IOException, MessagingException {
        prepare(message, from, recipient, code, validitySeconds, false);
    }

    public static void prepare(MimeMessage message, String from, String recipient, String code, long validitySeconds,
                               boolean reset) throws IOException, MessagingException {
        String purpose = reset ? "密码重置" : "注册";
        String intro = reset ? "你正在重置 WILD 账号密码。请回到找回密码页面，输入下方验证码。"
                : "欢迎加入 WILD。请回到注册页面，输入下方验证码，完成邮箱验证。";
        String validity = validitySeconds % 60 == 0 ? validitySeconds / 60 + " 分钟" : validitySeconds + " 秒";
        String escapedValidity = HtmlUtils.htmlEscape(validity);
        String html = TEMPLATE.getContentAsString(StandardCharsets.UTF_8)
                .replace("${validity}", escapedValidity)
                .replace("$validity", escapedValidity)
                .replace("$code", HtmlUtils.htmlEscape(code))
                .replace("$intro", HtmlUtils.htmlEscape(intro))
                .replace("$purpose", purpose)
                .replace("$preheader", reset ? "验证邮箱以重置密码。" : "完成邮箱验证，开启你的建筑创作。");

        MimeBodyPart plainText = new MimeBodyPart();
        plainText.setText("""
                WILD 建筑蓝图工作台

                %s
                你的%s验证码：%s
                请在 %s内完成验证。

                请勿向任何人透露验证码。如果这不是你的操作，请忽略此邮件。
                """.formatted(intro, purpose, code, validity), ENCODING);

        MimeBodyPart htmlText = new MimeBodyPart();
        htmlText.setText(html, ENCODING, "html");
        MimeBodyPart logo = new MimeBodyPart();
        logo.setDataHandler(new DataHandler(new ByteArrayDataSource(LOGO.getContentAsByteArray(), "image/png")));
        logo.setDisposition(Part.INLINE);
        logo.setFileName(LOGO.getFilename());
        logo.setContentID("<wild-logo>");
        MimeMultipart related = new MimeMultipart("related");
        related.addBodyPart(htmlText);
        related.addBodyPart(logo);
        MimeBodyPart htmlWithLogo = new MimeBodyPart();
        htmlWithLogo.setContent(related);

        MimeMultipart alternatives = new MimeMultipart("alternative");
        alternatives.addBodyPart(plainText);
        alternatives.addBodyPart(htmlWithLogo);
        message.setFrom(new InternetAddress(from));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(recipient));
        message.setSubject(reset ? "WILD · 密码重置验证码" : "WILD · 邮箱注册验证码", ENCODING);
        message.setContent(alternatives);
    }
}
