package edu.hawaii.its.api.controller;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

import edu.hawaii.its.api.configuration.SpringBootWebApplication;
import edu.hawaii.its.api.service.EmailService;
import edu.hawaii.its.api.service.GrouperService;
import edu.hawaii.its.api.service.MemberService;

/**
 * Sends malformed UH identifiers to GET /members/{uhIdentifier}/groupings through the real controller, security
 * filters and services, with only Grouper and email mocked. Each must be rejected with 400 by SubjectService's format
 * check, before any Grouper lookup and without a stack trace email.
 */
@ActiveProfiles("localTest")
@SpringBootTest(classes = { SpringBootWebApplication.class })
public class ManageSubjectResultsMalformedIdentifierTest {

    private static final String API_BASE_URL = "/api/groupings/v2.1/";

    @MockitoBean
    private GrouperService grouperService;

    @MockitoBean
    private EmailService emailService;

    @MockitoBean
    private MemberService memberService;

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    public void setUp() {
        mockMvc = webAppContextSetup(context).apply(springSecurity()).build();
        given(memberService.isCurrentUserAdmin()).willReturn(true);
    }

    @ParameterizedTest
    @ValueSource(strings = { "-", "--", "test-2", "__test", "test:test", "test.test", "test@test" })
    @WithMockUhAdmin
    public void malformedIdentifierReturnsBadRequestWithoutLookupOrEmail(String malformed) throws Exception {
        mockMvc.perform(get(API_BASE_URL + "members/" + malformed + "/groupings"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid Uh Member Exception"));

        verifyNoInteractions(grouperService);
        verifyNoInteractions(emailService);
    }
}
