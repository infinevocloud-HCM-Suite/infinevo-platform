package com.infinevo.payroll.compliance.form131;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.form16.DeductorDetails;
import com.infinevo.payroll.form16.exception.DeductorNotSetException;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** W-125.11 §4: the two endpoints' JSON, the 404 for an unknown payee, 409 without a deductor, 400 for a bad year. */
class Form131ControllerTest {

    private static final String BASE = "/api/v1/payroll/compliance/131";

    private Form131Service service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(Form131Service.class);
        ObjectMapper json = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        MappingJackson2HttpMessageConverter converter = new MappingJackson2HttpMessageConverter(json);
        mvc = MockMvcBuilders.standaloneSetup(new Form131Controller(service))
                .setMessageConverters(converter)
                .build();
    }

    @Test
    @DisplayName("payee list: data.payees[] with payeeId, name, panStatus, tdsDeducted, tdsDeposited, final")
    void payeeList() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.payees("2026-2027", "Q3"))
                .thenReturn(new Form131PayeeList(
                        "2026-2027",
                        "Q3",
                        LocalDate.of(2027, 2, 15),
                        false,
                        null,
                        null,
                        true,
                        List.of(new Form131PayeeList.Payee(
                                id,
                                "Asha Rao",
                                PanStatus.VALID,
                                1,
                                new BigDecimal("60000.00"),
                                new BigDecimal("6000.00"),
                                new BigDecimal("6000.00"),
                                new BigDecimal("0.00"),
                                false))));

        mvc.perform(get(BASE + "/2026-2027/Q3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dueDate").value("2027-02-15"))
                .andExpect(jsonPath("$.data.deductorSet").value(true))
                .andExpect(jsonPath("$.data.payees[0].payeeId").value(id.toString()))
                .andExpect(jsonPath("$.data.payees[0].panStatus").value("VALID"))
                .andExpect(jsonPath("$.data.payees[0].tdsDeducted").value(6000.00))
                .andExpect(jsonPath("$.data.payees[0].final").value(false));
    }

    @Test
    @DisplayName("statement: data.final, deductor, deductee, summary.tokenNumber, rows[].challans[]")
    void statement() throws Exception {
        UUID id = UUID.randomUUID();
        Form131Statement s = Form131Assembler.statement(
                TdsQuarter.parse("2026-2027", "Q3"),
                new DeductorDetails("Acme", "BLRA12345B", "AAACA1234A", null, "R", "S", "Director"),
                new Form131Assembler.PayeeFacts(id, "Asha Rao", null, PanStatus.MISSING, null, null),
                List.of(),
                Map.of(),
                Optional.empty(),
                null);
        when(service.statement("2026-2027", "Q3", id)).thenReturn(s);

        mvc.perform(get(BASE + "/2026-2027/Q3/payees/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.form").value("131"))
                .andExpect(jsonPath("$.data.final").value(false))
                .andExpect(jsonPath("$.data.deductor.tan").value("BLRA12345B"))
                .andExpect(jsonPath("$.data.deductee.pan").value("PAN not available"))
                .andExpect(jsonPath("$.data.summary.tdsDeducted").value(0.00))
                .andExpect(jsonPath("$.data.draftReasons[0]").exists());
    }

    @Test
    @DisplayName("an unknown or other tenant's payee is 404; no deductor 409; a year before 2026-27 400")
    void errors() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.statement("2026-2027", "Q3", id)).thenThrow(new PayeeNotFoundException("Payee not found"));
        mvc.perform(get(BASE + "/2026-2027/Q3/payees/" + id)).andExpect(status().isNotFound());

        UUID other = UUID.randomUUID();
        when(service.statement("2026-2027", "Q3", other)).thenThrow(new DeductorNotSetException());
        mvc.perform(get(BASE + "/2026-2027/Q3/payees/" + other)).andExpect(status().isConflict());

        when(service.payees("2025-2026", "Q3")).thenThrow(new Form131ValidationException("before 2026-27"));
        mvc.perform(get(BASE + "/2025-2026/Q3")).andExpect(status().isBadRequest());

        mvc.perform(get(BASE + "/2026-2027/Q3/payees/not-a-uuid")).andExpect(status().isBadRequest());
    }
}
