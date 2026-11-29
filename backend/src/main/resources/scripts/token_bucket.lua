-- Token bucket rate limiter, executed atomically inside Redis.
--
-- KEYS[1]  bucket key, e.g. rl:hold:user:42
-- ARGV[1]  capacity          (max burst size)
-- ARGV[2]  refill per second (tokens added per second)
-- ARGV[3]  tokens requested  (normally 1)
--
-- Returns { allowed (1|0), tokens left (floored), retry-after in ms (0 when allowed) }
--
-- Why a Lua script? Read-modify-write on the bucket must be atomic, otherwise two
-- concurrent requests could both read "1 token left" and both be let through.
-- Time comes from Redis (TIME), so app servers with skewed clocks cannot cheat.

local key       = KEYS[1]
local capacity  = tonumber(ARGV[1])
local refill    = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])

local t      = redis.call('TIME')
local now_ms = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local state  = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(state[1])
local ts     = tonumber(state[2])

if tokens == nil or ts == nil then
    -- first request from this client: start with a full bucket
    tokens = capacity
    ts     = now_ms
end

-- refill based on the time elapsed since the last request, never above capacity
local elapsed = math.max(0, now_ms - ts)
tokens = math.min(capacity, tokens + (elapsed / 1000) * refill)

local allowed  = 0
local retry_ms = 0
if tokens >= requested then
    tokens  = tokens - requested
    allowed = 1
else
    retry_ms = math.ceil(((requested - tokens) / refill) * 1000)
end

redis.call('HSET', key, 'tokens', tokens, 'ts', now_ms)
-- idle buckets disappear on their own once they would have refilled completely
redis.call('PEXPIRE', key, math.ceil(capacity / refill * 1000) + 1000)

return { allowed, math.floor(tokens), retry_ms }
