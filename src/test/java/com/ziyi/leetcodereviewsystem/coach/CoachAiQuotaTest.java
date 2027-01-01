package com.ziyi.leetcodereviewsystem.coach;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.HttpClient;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class CoachAiQuotaTest {
    CoachStore db;
    DataSourceTransactionManager manager;
    final AtomicReference<Instant> now=new AtomicReference<>(Instant.parse("2026-10-15T23:59:59Z"));
    final Clock clock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now.get();}};
    HttpServer server;
    URI endpoint;
    AtomicInteger hits=new AtomicInteger();
    AtomicReference<String> body=new AtomicReference<>();
    int responseStatus=200;
    @BeforeEach void setup() throws Exception {
        String schema="quota_fixture_"+UUID.randomUUID().toString().replace("-","");
        var source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:5432/leetcode_cost_test?currentSchema="+schema,"marilyn","");
        Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).cleanDisabled(true).load().migrate();
        db=new CoachStore(new JdbcTemplate(source));manager=new DataSourceTransactionManager(source);
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/responses",exchange->{
            hits.incrementAndGet();body.set(new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            byte[] bytes="{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Synthetic real-provider contract reply\"}]}]}".getBytes();
            exchange.sendResponseHeaders(responseStatus,bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}finally{exchange.close();}
        });server.start();endpoint=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/v1/responses");
    }
    @AfterEach void stop(){server.stop(0);}
    CoachAiQuota quota(int session,int daily){return new CoachAiQuota(db,manager,clock,session,daily,new BigDecimal("0.50"));}
    CoachProvider.Budget budget(String visitor){return new CoachProvider.Budget(visitor,UUID.randomUUID().toString());}
    CoachProvider.Context context(CoachProvider.Budget budget){return new CoachProvider.Context("Synthetic policy","Synthetic question",List.of(),List.of(),Instant.now().plusSeconds(45),budget);}
    OpenAiCoachProvider provider(CoachAiQuota quota){
        var provider=new OpenAiCoachProvider(JsonMapper.builder().build(),HttpClient.newHttpClient(),endpoint,"synthetic-test-key","gpt-6-luna",false,600,24000);
        ReflectionTestUtils.setField(provider,"quota",quota);return provider;
    }
    long calls(){return ((Number)db.one("select coalesce(sum(requests),0) as n from coach_ai_daily").get("n")).longValue();}

    @Test void sessionAllowsTenRealMessagesThenReturnsSamplesWithoutAnHttpCall(){
        var q=quota(10,100);var provider=provider(q);String visitor=UUID.randomUUID().toString();
        for(int i=0;i<10;i++)assertFalse(provider.respond(context(budget(visitor))).demo());
        var denied=provider.respond(context(budget(visitor)));
        assertTrue(denied.demo());assertEquals("session_limit",denied.fallbackReason());assertTrue(denied.text().contains("DEMO"));
        assertEquals(10,hits.get());assertEquals(10,calls());assertEquals(true,q.status(visitor).get("sampleReplies"));
    }
    @Test void zeroSessionLimitStopsEvenAnAlreadyAdmittedMessage(){
        var same=budget(UUID.randomUUID().toString());assertNull(quota(10,100).reserve(same,100));
        assertEquals("session_limit",quota(0,100).reserve(same,100));assertEquals(1,calls());
    }
    @Test void globalDailyCapIsSharedAcrossVisitorsAndRestarts(){
        var provider=provider(quota(10,2));
        for(int i=0;i<2;i++)assertFalse(provider.respond(context(budget(UUID.randomUUID().toString()))).demo());
        var afterRestart=provider(quota(10,2)).respond(context(budget(UUID.randomUUID().toString())));
        assertEquals("daily_limit",afterRestart.fallbackReason());assertEquals(2,hits.get());assertEquals(2,calls());
    }
    @Test void utcMidnightStartsANewDailyCounterWithoutResettingSessionOrLifetime(){
        var q=quota(2,1);String visitor=UUID.randomUUID().toString();assertNull(q.reserve(budget(visitor),100));
        assertEquals("daily_limit",q.reserve(budget(visitor),100));now.set(Instant.parse("2026-10-16T00:00:00Z"));
        assertNull(q.reserve(budget(visitor),100));assertEquals("session_limit",q.reserve(budget(visitor),100));
        assertEquals(2,calls());assertEquals(2,db.rows("select day from coach_ai_daily").size());
        assertEquals(200L,((Number)db.one("select reserved_microusd from coach_ai_budget").get("reservedMicrousd")).longValue());
    }
    @Test void everyToolAndReviewCallCountsGloballyButOneMessageCountsOncePerVisitor(){
        var q=quota(1,3);var provider=provider(q);var same=budget(UUID.randomUUID().toString());
        for(int i=0;i<3;i++)assertFalse(provider.respond(context(same)).demo());
        assertEquals("daily_limit",provider.respond(context(same)).fallbackReason());
        assertEquals(1,((Number)db.one("select messages from coach_ai_visitors").get("messages")).intValue());
        assertEquals(3,hits.get());assertEquals(3,calls());
    }
    @Test void lifetimeBudgetIsNeverResetByANewDayOrANewQuotaInstance(){
        var q=new CoachAiQuota(db,manager,clock,10,100,new BigDecimal("0.002"));
        assertNull(q.reserve(budget(UUID.randomUUID().toString()),2000));now.set(now.get().plusSeconds(86400));
        var restarted=new CoachAiQuota(db,manager,clock,10,100,new BigDecimal("0.002"));
        assertEquals("lifetime_budget",restarted.reserve(budget(UUID.randomUUID().toString()),1));assertEquals(1,calls());
    }
    @Test void concurrentVisitorsCannotExceedGlobalCap() throws Exception {
        var q=quota(10,7);var pool=Executors.newFixedThreadPool(8);var gate=new CountDownLatch(1);
        try{
            List<Future<Boolean>> futures=new ArrayList<>();
            for(int i=0;i<32;i++)futures.add(pool.submit(()->{gate.await();return q.reserve(budget(UUID.randomUUID().toString()),100)==null;}));
            gate.countDown();int admitted=0;for(var f:futures)if(f.get(20,TimeUnit.SECONDS))admitted++;
            assertEquals(7,admitted);assertEquals(7,calls());
        }finally{pool.shutdownNow();}
    }
    @Test void concurrentRequestsCannotExceedSessionCap() throws Exception {
        var q=quota(3,100);String visitor=UUID.randomUUID().toString();var pool=Executors.newFixedThreadPool(8);
        try{
            List<Future<Boolean>> futures=new ArrayList<>();for(int i=0;i<16;i++)futures.add(pool.submit(()->q.reserve(budget(visitor),100)==null));
            int admitted=0;for(var f:futures)if(f.get(20,TimeUnit.SECONDS))admitted++;assertEquals(3,admitted);assertEquals(3,calls());
        }finally{pool.shutdownNow();}
    }
    @Test void failedHttpAttemptsAreNotRefundedOrRetriedAutomatically(){
        responseStatus=503;var provider=provider(quota(10,1));var context=context(budget(UUID.randomUUID().toString()));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->provider.respond(context));
        assertTrue(provider.respond(context).demo());assertEquals(1,hits.get());assertEquals(1,calls());
    }
    @Test void missingContextFailsClosedAndOversizeRequestsNeverReachProvider(){
        var provider=provider(quota(10,100));assertEquals("missing_budget_context",provider.respond(context(null)).fallbackReason());
        ReflectionTestUtils.setField(provider,"maxRequestBytes",100);
        assertEquals("input_limit",provider.respond(context(budget(UUID.randomUUID().toString()))).fallbackReason());assertEquals(0,hits.get());assertEquals(0,calls());
    }
    @Test void everyPaidCallIncludesBoundedOutputAndNonReasoningStandardModel(){
        provider(quota(10,100)).respond(context(budget(UUID.randomUUID().toString())));
        var json=JsonMapper.builder().build().readTree(body.get());assertEquals(600,json.path("max_output_tokens").asInt());
        assertEquals("gpt-6-luna",json.path("model").asText());assertEquals("none",json.path("reasoning").path("effort").asText());assertEquals("default",json.path("service_tier").asText());
    }
    @Test void exhaustedBudgetInsideTutorReviewPreservesDemoLabel(){
        var provider=provider(quota(10,0));var review=new CoachTutorReview(provider,true);
        var result=review.check(new CoachProvider.Reply("Original candidate",List.of(),false),context(budget(UUID.randomUUID().toString())),"hint",1,false,"Synthetic reviewed facts");
        assertTrue(result.reply().demo());assertEquals("daily_limit",result.reply().fallbackReason());assertEquals(0,hits.get());
    }
    @Test void unavailableCounterStoreFailsClosed(){
        var broken=new CoachStore(new JdbcTemplate()){@Override public Map<String,Object> one(String sql,Object...args){throw new IllegalStateException("Synthetic store failure");}};
        var q=new CoachAiQuota(broken,manager,clock,10,100,new BigDecimal("0.50"));
        assertEquals("quota_unavailable",provider(q).respond(context(budget(UUID.randomUUID().toString()))).fallbackReason());assertEquals(0,hits.get());
    }
}
