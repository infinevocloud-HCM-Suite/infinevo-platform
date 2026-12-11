package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.infinevo.shared.security.PublicEndpoints;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ApprovalEmailActionControllerTest {

    private ApprovalEmailActionService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(ApprovalEmailActionService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ApprovalEmailActionController(service))
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    @DisplayName("public endpoints list includes both email-action preview and confirm paths")
    void publicEndpointsRegistered() {
        assertThat(PublicEndpoints.PATHS)
                .contains(PublicEndpoints.APPROVAL_EMAIL_PREVIEW, PublicEndpoints.APPROVAL_EMAIL_CONFIRM);
    }

    @Test
    @DisplayName("preview returns 200 for valid token and 404 for invalid token")
    void previewResponses() throws Exception {
        when(service.preview("good-token"))
                .thenReturn(new ApprovalEmailActionService.EmailActionPreviewResponse(
                        "READY",
                        "APPROVE",
                        "Confirm below to approve this request.",
                        "Rahul Sharma",
                        "Casual Leave",
                        "15 Dec 2026",
                        "17 Dec 2026",
                        "3 working days",
                        "Family event",
                        "LEAVE"));
        when(service.preview("bad-token")).thenThrow(new ApprovalEmailActionService.InvalidEmailActionTokenException());

        mockMvc.perform(get(PublicEndpoints.APPROVAL_EMAIL_PREVIEW).param("token", "good-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.requesterName").value("Rahul Sharma"));

        mockMvc.perform(get(PublicEndpoints.APPROVAL_EMAIL_PREVIEW).param("token", "bad-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("confirm returns 200 on success, 400 on missing reject reason, and 409 on conflict")
    void confirmResponses() throws Exception {
        when(service.confirm("good-token", "Approved"))
                .thenReturn(new ApprovalEmailActionService.EmailActionConfirmResponse(
                        "COMPLETED", "APPROVED", "PENDING", "Request approved. Moved to the next approver."));
        when(service.confirm("reject-token", ""))
                .thenThrow(new IllegalArgumentException("Please enter a reason when rejecting a request"));
        when(service.confirm("stale-token", "ok"))
                .thenThrow(new IllegalStateException("This request has already been approved."));

        mockMvc.perform(post(PublicEndpoints.APPROVAL_EMAIL_CONFIRM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"good-token\",\"comment\":\"Approved\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("APPROVED"));

        mockMvc.perform(post(PublicEndpoints.APPROVAL_EMAIL_CONFIRM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"reject-token\",\"comment\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mockMvc.perform(post(PublicEndpoints.APPROVAL_EMAIL_CONFIRM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"stale-token\",\"comment\":\"ok\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }
}
