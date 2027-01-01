package com.ziyi.leetcodereviewsystem.coach;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Reserve BEFORE every outbound call; never refund ambiguous failures or timeouts. */
@Service
public class CoachAiQuota {
    private final CoachStore db;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final int sessionLimit, dailyLimit;
    private final long lifetimeBudget;
    public CoachAiQuota(CoachStore db, PlatformTransactionManager manager, Clock clock,
            @Value("${coach.ai.session-message-limit:10}") int sessionLimit,
            @Value("${coach.ai.daily-request-limit:100}") int dailyLimit,
            @Value("${coach.ai.lifetime-budget-usd:0.50}") BigDecimal dollars) {
        if(sessionLimit<0||sessionLimit>100||dailyLimit<0||dailyLimit>10000||dollars.signum()<0||dollars.compareTo(BigDecimal.TEN)>0)
            throw new IllegalArgumentException("Invalid AI budget configuration");
        this.db=db;this.clock=clock;this.sessionLimit=sessionLimit;this.dailyLimit=dailyLimit;
        this.lifetimeBudget=dollars.movePointRight(6).setScale(0,RoundingMode.DOWN).longValueExact();
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    public String reserve(CoachProvider.Budget context, long worstCaseMicrousd) {
        if(context==null||worstCaseMicrousd<1)return "missing_budget_context";
        UUID.fromString(context.visitor());UUID.fromString(context.message());
        return tx.execute(status->{
            // One short, shared row lock serializes reservations across threads/instances.
            long spent=((Number)db.one("select reserved_microusd from coach_ai_budget where id=1 for update").get("reservedMicrousd")).longValue();
            LocalDate day=LocalDate.ofInstant(clock.instant(),ZoneOffset.UTC);
            db.update("insert into coach_ai_daily(day) values (?) on conflict do nothing",day);
            int calls=((Number)db.one("select requests from coach_ai_daily where day=?",day).get("requests")).intValue();
            db.update("insert into coach_ai_visitors(id) values (?::uuid) on conflict do nothing",context.visitor());
            int messages=((Number)db.one("select messages from coach_ai_visitors where id=?::uuid",context.visitor()).get("messages")).intValue();
            boolean admitted=!db.rows("select message_id from coach_ai_admitted_messages where visitor_id=?::uuid and message_id=?::uuid",context.visitor(),context.message()).isEmpty();
            if(sessionLimit==0||(!admitted&&messages>=sessionLimit))return "session_limit";
            if(calls>=dailyLimit)return "daily_limit";
            if(worstCaseMicrousd>lifetimeBudget-spent)return "lifetime_budget";
            if(!admitted){
                db.update("insert into coach_ai_admitted_messages(visitor_id,message_id) values (?::uuid,?::uuid)",context.visitor(),context.message());
                db.update("update coach_ai_visitors set messages=messages+1 where id=?::uuid",context.visitor());
            }
            db.update("update coach_ai_daily set requests=requests+1 where day=?",day);
            db.update("update coach_ai_budget set reserved_microusd=reserved_microusd+? where id=1",worstCaseMicrousd);
            return null;
        });
    }
    public Map<String,Object> status(String visitor) {
        LocalDate day=LocalDate.ofInstant(clock.instant(),ZoneOffset.UTC);
        var daily=db.rows("select requests from coach_ai_daily where day=?",day);
        var sessions=db.rows("select messages from coach_ai_visitors where id=?::uuid",visitor);
        long spent=((Number)db.one("select reserved_microusd from coach_ai_budget where id=1").get("reservedMicrousd")).longValue();
        int requests=daily.isEmpty()?0:((Number)daily.getFirst().get("requests")).intValue();
        int messages=sessions.isEmpty()?0:((Number)sessions.getFirst().get("messages")).intValue();
        return Map.of("day",day.toString(),"timezone","UTC","dailyLimit",dailyLimit,"sessionLimit",sessionLimit,
                "dailyRequestsUsed",requests,"sessionMessagesUsed",messages,
                "sampleReplies",requests>=dailyLimit||messages>=sessionLimit||spent>=lifetimeBudget);
    }
}
