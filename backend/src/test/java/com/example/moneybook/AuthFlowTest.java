package com.example.moneybook;
import com.fasterxml.jackson.databind.*; import org.junit.jupiter.api.Test; import org.springframework.beans.factory.annotation.Autowired; import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc; import org.springframework.boot.test.context.SpringBootTest; import org.springframework.http.MediaType; import org.springframework.test.web.servlet.MockMvc; import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*; import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest @AutoConfigureMockMvc class AuthFlowTest {
 @Autowired MockMvc mvc; @Autowired ObjectMapper json;
 @Test void signupCreatesLedgerAndDefaultCategories() throws Exception {var body="{\"email\":\"demo@example.com\",\"password\":\"password123\",\"nickname\":\"데모\"}";var raw=mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty()).andReturn().getResponse().getContentAsString();var auth=json.readTree(raw);mvc.perform(get("/api/v1/ledgers/"+auth.get("ledgerId").asLong()+"/categories").header("Authorization","Bearer "+auth.get("accessToken").asText())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5));}
}

