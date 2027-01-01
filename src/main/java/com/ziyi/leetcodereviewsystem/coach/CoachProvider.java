package com.ziyi.leetcodereviewsystem.coach;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public interface CoachProvider {
    record Budget(String visitor,String message) {}
    record Context(String instructions, String input, List<Map<String, Object>> tools,
                   List<Map<String,Object>> continuation, java.time.Instant deadline, Budget budget) {
        public Context(String instructions,String input,List<Map<String,Object>> tools,List<Map<String,Object>> continuation,java.time.Instant deadline){this(instructions,input,tools,continuation,deadline,null);}
        public Context(String instructions,String input,List<Map<String,Object>> tools){
            this(instructions,input,tools,List.of(),java.time.Instant.now().plusSeconds(45));
        }
        public Context {
            Objects.requireNonNull(instructions);
            Objects.requireNonNull(input);
            continuation=List.copyOf(continuation);
            Objects.requireNonNull(deadline);
            tools = tools == null ? List.of() : tools.stream().map(Map::copyOf).toList();
        }
    }

    record Reply(String text, List<ToolCall> calls, boolean demo, String fallbackReason) {
        public Reply(String text,List<ToolCall> calls,boolean demo){this(text,calls,demo,null);}
        public Reply {
            calls = List.copyOf(calls);
        }
    }

    record ToolCall(String id, String name, String arguments) { }

    static Reply sample(String reason) {
        return new Reply("[DEMO / Sample reply — no AI request] 请描述你尝试过的步骤，以及具体卡住的位置。", List.of(), true, reason);
    }
    Reply respond(Context context);
}
