package com.nearperks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nearperks.utils.CacheTtl;
import io.lettuce.core.RedisClient;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in integration test. Uses only temporary keys on the isolated check Redis. */
class RedisExpiryIT {
    private static final int N = 1000;
    private static final String CLOCK = "local t=redis.call('TIME'); " +
            "local ms=t[1]*1000+math.floor(t[2]/1000); ";
    private static final String WRITE = CLOCK +
            "for i,k in ipairs(KEYS) do redis.call('SET',k,'','NX','PXAT',ms+1000*ARGV[i]) end; return ms";
    private static final String COUNT = CLOCK +
            "local a={ms}; for i=1,#KEYS,1000 do " +
            "table.insert(a,redis.call('EXISTS',unpack(KEYS,i,i+999))) end; return a";

    @Test
    void compareEqualAgeBatches() throws Exception {
        String prefix = "np:ttl-test:" + UUID.randomUUID() + ":";
        String[] keys = new String[6*N], ttl = new String[keys.length];
        int[][] planned = new int[6][11], observed = new int[6][11];
        for (int i=0; i<keys.length; i++) {
            int group = i/N;
            int seconds = group%2==0 ? 30 : (int)CacheTtl.MISSING_ACTIVITY.seconds();
            keys[i] = prefix+i;
            ttl[i] = Integer.toString(seconds);
            planned[group][seconds-25]++;
        }
        RedisClient client = RedisClient.create("redis://127.0.0.1:26379");
        List<Long> times = new ArrayList<>();
        try (StatefulRedisConnection<String,String> connection = client.connect()) {
            RedisCommands<String,String> redis = connection.sync();
            long start = redis.eval(WRITE, ScriptOutputType.INTEGER, keys, ttl);
            int[] previous = new int[6];
            for (int second=24; second<=35; second++) {
                long now = redis.eval(CLOCK+"return ms", ScriptOutputType.INTEGER);
                Thread.sleep(Math.max(0, start + second*1000L + 500 - now));
                List<Long> sample = redis.eval(COUNT, ScriptOutputType.MULTI, keys);
                long elapsed = sample.get(0)-start;
                times.add(elapsed);
                assertEquals(second, elapsed/1000, "missed observation window");
                for (int g=0; g<6; g++) {
                    int left = sample.get(g+1).intValue();
                    if (second==24) assertEquals(N,left);
                    else observed[g][second-25] = previous[g]-left;
                    previous[g]=left;
                }
            }
        } finally {
            client.shutdown();
        }
        for (int g=0; g<6; g++) {
            assertArrayEquals(planned[g],observed[g]);
            assertEquals(N,Arrays.stream(observed[g]).sum());
            if (g%2==1) assertTrue(Arrays.stream(observed[g]).max().getAsInt()<N);
        }
        Map<String,Object> report = new LinkedHashMap<>();
        report.put("date",LocalDate.now().toString());
        report.put("keysPerGroup",N);
        report.put("firstSecond",25);
        report.put("sampleMs",times);
        report.put("fixed",Arrays.asList(observed[0],observed[2],observed[4]));
        report.put("random",Arrays.asList(observed[1],observed[3],observed[5]));
        Files.write(Paths.get("target","expiry.json"),
            new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
    }
}
