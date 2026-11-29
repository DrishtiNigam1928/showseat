-- Compare-and-delete: only the user who owns the hold may release it.
-- Without this check, user A's late "release" could delete user B's brand-new hold.
-- KEYS[1] = hold key, ARGV[1] = expected owner (user id)
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('DEL', KEYS[1])
end
return 0
