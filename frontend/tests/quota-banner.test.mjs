import test from 'node:test';
import assert from 'node:assert/strict';
import {quotaBanner} from '../src/quota-banner.mjs';
test('quota banner is visible for global, session and lifetime exhaustion',()=>{
 const text="Today's free AI quota is used up; showing sample replies.";
 assert.equal(quotaBanner({sampleReplies:true}),text);
 for(const reason of ['session_limit','daily_limit','lifetime_budget','quota_unavailable'])assert.equal(quotaBanner({},reason),text);
});
test('new-day availability clears the banner and input overflow is labelled accurately',()=>{
 assert.equal(quotaBanner({sampleReplies:false}),null);
 assert.equal(quotaBanner({sampleReplies:false,day:'2026-10-16'},'daily_limit','2026-10-15'),null);
 assert.match(quotaBanner({},'input_limit'),/too large/);
});

test('restoring the configured cap clears stale daily or session banners',()=>{
 for(const reason of ['daily_limit','session_limit'])assert.equal(quotaBanner({sampleReplies:false,day:'2026-10-15'},reason,'2026-10-15'),null);
});
