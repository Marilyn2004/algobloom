package com.ziyi.leetcodereviewsystem.coach;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
final class CoachVisitorSession {
    private CoachVisitorSession(){}
    static String key(HttpServletRequest request){
        var session=request.getSession();
        synchronized(session){
            String key=(String)session.getAttribute("COACH_AI_VISITOR");
            if(key==null){key=UUID.randomUUID().toString();session.setAttribute("COACH_AI_VISITOR",key);}
            return key;
        }
    }
}
