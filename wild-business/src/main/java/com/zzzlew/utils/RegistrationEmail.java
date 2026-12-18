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
        String validity = validitySeconds % 60 == 0 ? validitySeconds / 60 + " 分钟" : validitySeconds + " 秒";
        String escapedValidity = HtmlUtils.htmlEscape(validity);
        String html = TEMPLATE.getContentAsString(StandardCharsets.UTF_8)
                .replace("${validity}", escapedValidity)
                .replace("$validity", escapedValidity)
                .replace("$code", HtmlUtils.htmlEscape(code));

        MimeBodyPart plainText = new MimeBodyPart();
        plainText.setText("""
                欢迎加入 WILD 建筑蓝图工作台。

                你的注册验证码：%s
                请在 %s内返回注册页面完成验证。

                请勿向任何人透露验证码。如果这不是你的操作，请忽略此邮件。
                """.formatted(code, validity), ENCODING);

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
        message.setSubject("WILD · 邮箱注册验证码", ENCODING);
        message.setContent(alternatives);
    }
}
