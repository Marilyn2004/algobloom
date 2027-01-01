package com.ziyi.leetcodereviewsystem.coach;
import com.ziyi.leetcodereviewsystem.LocalTestDatabaseConfiguration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(LocalTestDatabaseConfiguration.class)
@Transactional
class CoachQuotaHttpTest {
    @Autowired MockMvc mvc;@Autowired CoachStore db;@Autowired CoachLearningService learning;
    @MockitoBean CoachProvider provider;
    String user,conversation;MockHttpSession session;
    @BeforeEach void setup(){
        user="quota_http_"+UUID.randomUUID();db.update("insert into coach_users(username,password_hash) values (?,?)",user,"synthetic-unused-hash");
        conversation=learning.conversation(user).get("id").toString();session=new MockHttpSession();
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of(new SimpleGrantedAuthority("ROLE_LEARNER"))));session.setAttribute("SPRING_SECURITY_CONTEXT",context);
        when(provider.respond(any())).thenReturn(CoachProvider.sample("daily_limit"));
    }
    Map<String,Object> postMessage(String request) throws Exception {
        var csrf=(Map<String,Object>)db.parse(mvc.perform(get("/api/v2/auth/csrf").session(session)).andReturn().getResponse().getContentAsString());
        var result=mvc.perform(post("/api/v2/conversations/"+conversation+"/messages").session(session)
                .header(csrf.get("headerName").toString(),csrf.get("token")).contentType("application/json")
                .content(db.json(Map.of("requestId",request,"content","Explain a stack briefly","intent","concept","visitor","forged-client-id"))))
                .andExpect(status().isOk()).andReturn();
        return (Map<String,Object>)db.parse(result.getResponse().getContentAsString());
    }
    @Test void persistedFallbackIsLabelledAndRetryDoesNotCallProviderAgain() throws Exception {
        var first=postMessage("quota-idempotent-request");assertEquals(true,first.get("demo"));
        assertEquals("daily_limit",((Map<?,?>)first.get("message")).get("fallbackReason"));
        assertEquals(first,postMessage("quota-idempotent-request"));verify(provider,times(1)).respond(any());
    }
    @Test void visitorIdentityComesFromServerSessionAndIsStableAcrossMessages() throws Exception {
        postMessage("quota-http-message-one");postMessage("quota-http-message-two");
        var capture=org.mockito.ArgumentCaptor.forClass(CoachProvider.Context.class);verify(provider,times(2)).respond(capture.capture());
        var first=capture.getAllValues().getFirst().budget();var second=capture.getAllValues().getLast().budget();
        assertNotNull(first);assertEquals(first.visitor(),second.visitor());assertNotEquals(first.message(),second.message());
        assertEquals(session.getAttribute("COACH_AI_VISITOR"),first.visitor());assertNotEquals("forged-client-id",first.visitor());
    }
    @Test void quotaStatusRequiresLogin() throws Exception {
        mvc.perform(get("/api/v2/ai/quota")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/ai/quota").session(session)).andExpect(status().isOk()).andExpect(jsonPath("$.timezone").value("UTC"));
    }
}
