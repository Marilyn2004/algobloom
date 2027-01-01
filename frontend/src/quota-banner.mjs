export function quotaBanner(status,reason,fallbackDay) {
 if(fallbackDay&&status?.day&&fallbackDay!==status.day)reason=null;
 if(status?.sampleReplies===false&&['daily_limit','session_limit'].includes(reason))reason=null;
 if(status?.sampleReplies||['session_limit','daily_limit','lifetime_budget','quota_unavailable','missing_budget_context','missing_budget_guard'].includes(reason))
  return "Today's free AI quota is used up; showing sample replies.";
 if(reason==='input_limit')return 'This message is too large for the free AI demo; showing a sample reply.';
 return null;
}
