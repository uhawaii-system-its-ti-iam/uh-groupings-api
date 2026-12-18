package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.io.IOException;
import java.net.InetAddress;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

import edu.hawaii.its.api.configuration.SpringBootWebApplication;
import edu.internet2.middleware.grouperClient.util.GrouperClientConfig;
import edu.internet2.middleware.grouperClientExt.org.apache.http.entity.ContentType;
import edu.internet2.middleware.grouperClientExt.org.apache.http.entity.StringEntity;
import edu.internet2.middleware.grouperClientExt.org.apache.http.impl.bootstrap.HttpServer;
import edu.internet2.middleware.grouperClientExt.org.apache.http.impl.bootstrap.ServerBootstrap;
import edu.internet2.middleware.grouperClientExt.org.apache.http.protocol.HttpCoreContext;

@ActiveProfiles("localTest")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@SpringBootTest(classes = SpringBootWebApplication.class, properties = {
        "email.is.enabled=true", "management.health.mail.enabled=false", "groupings.catalog.refresh-initial-delay-ms=3600000"
})
class TestGrouperOutage {
    private static final String GROUPER_PROPERTY_PREFIX = "grouperClient.webService.";
    private static final String ENDPOINT = "/api/groupings/v2.1/members/test-user/is-admin";
    private static final Instant START = Instant.parse("2026-12-03T23:00:00Z");

    @Autowired
    private WebApplicationContext context;

    @MockitoSpyBean
    private EmailService emailService;

    @MockitoBean
    private JavaMailSender mailSender;

    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private HttpServer grouper;
    private Map<String, String> overrides;
    private final Map<String, String> previousOverrides = new HashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws IOException {
        overrides = GrouperClientConfig.retrieveConfig().propertiesOverrideMap();
        overrideGrouperProperty("user.label", "login");
        overrideGrouperProperty("login", "test-user");
        overrideGrouperProperty("password", "test-password");
        doAnswer(invocation -> now.get()).when(emailService).currentTime();
        mvc = webAppContextSetup(context).build();
    }

    @AfterEach
    void restoreGrouperConfiguration() {
        if (grouper != null) {
            grouper.stop();
        }
        previousOverrides.forEach((key, value) -> {
            if (value == null) {
                overrides.remove(key);
            } else {
                overrides.put(key, value);
            }
        });
    }

    private void overrideGrouperProperty(String property, String value) {
        String key = GROUPER_PROPERTY_PREFIX + property;
        previousOverrides.put(key, overrides.put(key, value));
    }

    @Test
    void retriesGrouperReadAfterConnectionFailure() throws Exception {
        startGrouperStub(2);

        mvc.perform(get(ENDPOINT)).andExpect(status().isOk()).andExpect(content().string("true"));
        assertEquals(2, requests.get());

        now.set(START.plusSeconds(60));
        emailService.sendDueGrouperDigests();
        verifyNoInteractions(mailSender);
    }

    @Test
    void returns503AndSendsOneDigestWhenRetriesAreExhausted() throws Exception {
        startGrouperStub(0);

        for (int i = 0; i < 2; i++) {
            mvc.perform(get(ENDPOINT)).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.resultCode").value("BACKEND_UNAVAILABLE"));
            assertEquals(3 * (i + 1), requests.get());
        }
        verifyNoInteractions(mailSender);

        now.set(START.plusSeconds(60));
        emailService.sendDueGrouperDigests();

        var message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, timeout(5000)).send(message.capture());
        String body = message.getValue().getText();
        assertTrue(body.contains("Total Failures: 2"));
        assertTrue(body.contains("Endpoint: " + ENDPOINT));
        assertTrue(body.contains("HasMembersCommand failed after 3 attempt(s)"));
        assertTrue(body.contains("Occurrences: 2"));
        assertEquals(1, body.lines().filter("Representative API Stack Trace:"::equals).count());
    }

    private void startGrouperStub(int successfulAttempt) throws IOException {
        // GrouperClient looks up its response headers by exact name, which JDK HttpServer changes.
        grouper = ServerBootstrap.bootstrap()
                .setLocalAddress(InetAddress.getByName("127.0.0.1"))
                .registerHandler("*", (request, response, context) -> {
                    if (requests.incrementAndGet() != successfulAttempt) {
                        HttpCoreContext.adapt(context).getConnection().shutdown();
                        return;
                    }
                    response.setHeader("X-Grouper-success", "T");
                    response.setHeader("X-Grouper-resultCode", "SUCCESS");
                    response.setEntity(new StringEntity("""
                            {"WsHasMemberResults":{
                              "resultMetadata":{"resultCode":"SUCCESS","success":"T"},
                              "results":[{"resultMetadata":{"resultCode":"IS_MEMBER","success":"T"}}]
                            }}
                            """, ContentType.APPLICATION_JSON));
                }).create();
        grouper.start();
        overrideGrouperProperty("url", "http://127.0.0.1:" + grouper.getLocalPort());
    }
}
