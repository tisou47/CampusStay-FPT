package vn.fpt.campusstay.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;
import vn.fpt.campusstay.service.notification.PushSender;

class PushSenderConfigTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @TempDir
    Path dir;

    /** TC-NTF-502: Google refuses a token request signed in the future, so a demo clock jump must not date it. */
    @Test
    void signsWithRealTimeAfterDemoJump() throws Exception {
        AtomicReference<String> form = new AtomicReference<>();
        HttpServer google = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        google.createContext("/token", exchange -> {
            form.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(400, -1); // the send stops here: nothing goes to FCM
            exchange.close();
        });
        google.start();
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String pem = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
            Path credentials = Files.writeString(dir.resolve("account.json"), json.writeValueAsString(Map.of(
                    "project_id", "campusstay-test", "client_email", "push@campusstay-test.example", "private_key", pem,
                    "token_uri", "http://localhost:" + google.getAddress().getPort() + "/token")));
            new ApplicationContextRunner().withUserConfiguration(TimeConfig.class, PushSenderConfig.class)
                    .withBean(JsonMapper.class, () -> json).withBean(DemoProperties.class, () -> new DemoProperties(true))
                    .withPropertyValues("campusstay.push.fcm-credentials-file=" + credentials)
                    .run(context -> {
                        context.getBean(DemoClock.class).apply(Duration.ofDays(8));
                        context.getBean(PushSender.class).send("device", "t", "b", null);
                    });
        } finally {
            google.stop(0);
        }
        String jwt = URLDecoder.decode(form.get(), StandardCharsets.UTF_8).split("assertion=")[1].split("&")[0];
        long iat = json.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1])).get("iat").asLong();
        assertThat(Instant.ofEpochSecond(iat)).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(5));
    }
}
