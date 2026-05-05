-- KEYS[1] = coupon:{couponId}:count       (발급 카운터)
-- KEYS[2] = coupon:{couponId}:issued:{userId} (멱등성 키)
-- ARGV[1] = totalCount
--
-- return {1, seq}  발급 성공 (seq = N번째)
-- return {0, 0}    소진

local existing = redis.call('GET', KEYS[2])
if existing then
    return {1, tonumber(existing)}
end

local current = tonumber(redis.call('GET', KEYS[1]) or '0')
if current >= tonumber(ARGV[1]) then
    return {0, 0}
end

local seq = redis.call('INCR', KEYS[1])
redis.call('SET', KEYS[2], tostring(seq))

return {1, seq}
