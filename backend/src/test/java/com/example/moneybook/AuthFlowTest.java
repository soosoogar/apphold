package com.example.moneybook;
import com.fasterxml.jackson.databind.*; import org.junit.jupiter.api.Test; import org.springframework.beans.factory.annotation.Autowired; import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc; import org.springframework.boot.test.context.SpringBootTest; import org.springframework.http.MediaType; import org.springframework.test.web.servlet.MockMvc; import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*; import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest @AutoConfigureMockMvc class AuthFlowTest {
 @Autowired MockMvc mvc; @Autowired ObjectMapper json;
 @Test void refreshTokenIssuesAccessAndCanBeRevoked() throws Exception {
     var signup = """
             {"email":"refresh@example.com","password":"password123","nickname":"Refresh"}
             """;
     var raw = mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(signup))
             .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
     var session = json.readTree(raw);
     var body = json.createObjectNode().put("refreshToken", session.get("refreshToken").asText()).toString();
     var renewed = mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content(body))
             .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
     mvc.perform(get("/api/v1/ledgers/" + session.get("ledgerId").asLong() + "/categories")
             .header("Authorization", "Bearer " + json.readTree(renewed).get("accessToken").asText()))
             .andExpect(status().isOk());
     mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content(body))
             .andExpect(status().isNoContent());
     mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content(body))
             .andExpect(status().isUnauthorized());
 }
 @Test void signupCreatesLedgerAndDefaultCategories() throws Exception {var body="{\"email\":\"demo@example.com\",\"password\":\"password123\",\"nickname\":\"데모\"}";var raw=mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isNotEmpty()).andReturn().getResponse().getContentAsString();var auth=json.readTree(raw);mvc.perform(get("/api/v1/ledgers/"+auth.get("ledgerId").asLong()+"/categories").header("Authorization","Bearer "+auth.get("accessToken").asText())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5));}
}

