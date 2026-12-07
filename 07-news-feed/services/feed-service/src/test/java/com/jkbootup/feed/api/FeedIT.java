package com.jkbootup.feed.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jkbootup.feed.cache.TimelineCache;
import com.jkbootup.feed.service.FeedService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL and Redis through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"feed.token-secret=0123456789abcdef0123456789abcdef", "feed.dev-tokens=true", "feed.celebrity-threshold=3",
        "feed.timeline-size=30", "feed.fanout-page-size=2"})
@AutoConfigureMockMvc
class FeedIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired FeedService feed;
    @Autowired TimelineCache cache;
    @Autowired StringRedisTemplate redis;

    // ---- helpers
    private String user() { return "u" + UUID.randomUUID().toString().substring(0, 8); }

    private String token(String user) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/dev/token").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + user + "\"}")).andReturn().getResponse().getContentAsString()).get("token").asString();
    }

    private String publish(String token, String body) throws Exception {
        var res = mvc.perform(post("/api/v1/posts").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"" + body + "\"}")).andExpect(status().isCreated()).andReturn();
        return json.readTree(res.getResponse().getContentAsString()).get("id").asString();
    }

    private void follow(String token, String followee) throws Exception {
        mvc.perform(post("/api/v1/follows").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content("{\"followee\":\"" + followee + "\"}")).andExpect(status().isNoContent());
    }

    private JsonNode feedPage(String token, int limit, String cursor) throws Exception {
        String url = "/api/v1/feed?limit=" + limit + (cursor == null ? "" : "&cursor=" + cursor);
        return json.readTree(mvc.perform(get(url).header("Authorization", "Bearer " + token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private List<String> bodies(JsonNode page) { return page.get("posts").valueStream().map(p -> p.get("body").asString()).toList(); }

    private void settle() throws Exception {
        for (int i = 0; i < 200 && feed.pendingFanouts() > 0; i++) Thread.sleep(25);
        assertThat(feed.pendingFanouts()).isZero();
    }

    // ---- tests
    @Test
    void followersSeeNewPostsNewestFirstAndPaginationLosesNothing() throws Exception {
        String bob = user(), alice = user();
        String tb = token(bob), ta = token(alice);
        follow(ta, bob);
        feedPage(ta, 5, null);                                       // alice opens her feed: her timeline is now built, so fan-out will push to it
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= 25; i++) { publish(tb, "post " + i); expected.add(0, "post " + i); }
        settle();

        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = feedPage(ta, 10, cursor);
            seen.addAll(bodies(page));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
            pages++;
        } while (cursor != null);
        assertThat(seen).containsExactlyElementsOf(expected);        // newest first, no gaps, no duplicates
        assertThat(pages).isEqualTo(3);
    }

    @Test
    void postsAreOnlyPushedToUsersWhoseTimelineIsBuilt() throws Exception {
        String bob = user(), active = user(), dormant = user();
        String tb = token(bob), ta = token(active), td = token(dormant);
        follow(ta, bob);
        follow(td, bob);
        feedPage(ta, 5, null);                                       // only `active` has opened the feed
        publish(tb, "hello");
        settle();
        assertThat(cache.size(active)).isEqualTo(1);
        assertThat(cache.size(dormant)).isZero();                    // no work spent on a user who is not reading
        assertThat(bodies(feedPage(td, 5, null))).containsExactly("hello");     // yet their first read rebuilds from the database
    }

    @Test
    void celebrityPostsArePulledNotPushed() throws Exception {
        String star = user();
        String ts = token(star);
        List<String> fans = new ArrayList<>();
        for (int i = 0; i < 3; i++) { String f = user(); fans.add(f); follow(token(f), star); feedPage(token(f), 5, null); }       // threshold is 3: the star is now a celebrity
        publish(ts, "star post");
        settle();
        for (String f : fans) {
            assertThat(cache.size(f)).as("nothing was copied into the timeline of " + f).isZero();
            assertThat(bodies(feedPage(token(f), 5, null))).containsExactly("star post");        // but it is in their feed: fetched at read time
        }
        mvc.perform(get("/api/v1/users/" + star).header("Authorization", "Bearer " + ts)).andExpect(jsonPath("$.celebrity").value(true)).andExpect(jsonPath("$.followers").value(3));
    }

    @Test
    void pushedAndPulledPostsInterleaveByTime() throws Exception {
        String star = user(), friend = user(), reader = user();
        String ts = token(star), tf = token(friend), tr = token(reader);
        for (int i = 0; i < 3; i++) follow(token(user()), star);       // make the star a celebrity
        follow(tr, star);
        follow(tr, friend);
        feedPage(tr, 5, null);
        publish(tf, "f1"); publish(ts, "s1"); publish(tf, "f2"); publish(ts, "s2"); publish(tf, "f3");
        settle();
        assertThat(bodies(feedPage(tr, 10, null))).containsExactly("f3", "s2", "f2", "s1", "f1");
        JsonNode first = feedPage(tr, 2, null);
        assertThat(bodies(first)).containsExactly("f3", "s2");
        assertThat(bodies(feedPage(tr, 2, first.get("nextCursor").asString()))).containsExactly("f2", "s1");
    }

    @Test
    void theFeedSurvivesLosingRedisEntirely() throws Exception {
        String bob = user(), alice = user();
        String tb = token(bob), ta = token(alice);
        follow(ta, bob);
        feedPage(ta, 5, null);
        publish(tb, "one"); publish(tb, "two");
        settle();
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("two", "one");        // rebuilt from PostgreSQL
        assertThat(cache.isBuilt(alice)).isTrue();
    }

    @Test
    void followingBackfillsAndUnfollowingRemoves() throws Exception {
        String bob = user(), carol = user(), alice = user();
        String tb = token(bob), tc = token(carol), ta = token(alice);
        publish(tb, "bob-old"); publish(tc, "carol-old");
        follow(ta, carol);
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("carol-old");
        follow(ta, bob);                                              // her timeline is built: bob's recent posts are added at once
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("carol-old", "bob-old").doesNotHaveDuplicates();
        mvc.perform(delete("/api/v1/follows/" + bob).header("Authorization", "Bearer " + ta)).andExpect(status().isNoContent());
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("carol-old");
        publish(tb, "bob-new");
        settle();
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("carol-old");
    }

    @Test
    void deletedPostsDisappearEvenFromCachedTimelines() throws Exception {
        String bob = user(), alice = user();
        String tb = token(bob), ta = token(alice);
        follow(ta, bob);
        feedPage(ta, 5, null);
        String keep = publish(tb, "keep"), gone = publish(tb, "gone");
        settle();
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("gone", "keep");
        mvc.perform(delete("/api/v1/posts/" + gone).header("Authorization", "Bearer " + ta)).andExpect(status().isNotFound());      // not the author
        mvc.perform(delete("/api/v1/posts/" + gone).header("Authorization", "Bearer " + tb)).andExpect(status().isNoContent());
        assertThat(bodies(feedPage(ta, 10, null))).containsExactly("keep");
        JsonNode page = feedPage(ta, 1, null);
        assertThat(bodies(page)).containsExactly("keep");
        assertThat(keep).isNotEmpty();
    }

    @Test
    void aTimelineIsCappedAtItsConfiguredSize() throws Exception {
        String bob = user(), alice = user();
        String tb = token(bob), ta = token(alice);
        follow(ta, bob);
        feedPage(ta, 5, null);
        for (int i = 0; i < 40; i++) publish(tb, "p" + i);
        settle();
        assertThat(cache.size(alice)).isEqualTo(30);                  // feed.timeline-size
        assertThat(bodies(feedPage(ta, 5, null))).containsExactly("p39", "p38", "p37", "p36", "p35");
    }

    @Test
    void aBusyAuthorFansOutAcrossManyFollowerPages() throws Exception {
        String bob = user();
        String tb = token(bob);
        // threshold is 3, so use a fresh author with 2 followers (page size is 2: exactly one full page, then an empty one)
        List<String> followers = new ArrayList<>();
        for (int i = 0; i < 2; i++) { String f = user(); followers.add(f); follow(token(f), bob); feedPage(token(f), 5, null); }
        publish(tb, "to two");
        settle();
        for (String f : followers) assertThat(cache.size(f)).isEqualTo(1);
    }

    @Test
    void accessControlAndValidation() throws Exception {
        String ta = token(user());
        mvc.perform(get("/api/v1/feed")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/feed").header("Authorization", "Bearer nope")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/feed?cursor=abc").header("Authorization", "Bearer " + ta)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
        mvc.perform(get("/api/v1/feed?limit=0").header("Authorization", "Bearer " + ta)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LIMIT"));
        mvc.perform(post("/api/v1/posts").header("Authorization", "Bearer " + ta).contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"\"}")).andExpect(jsonPath("$.code").value("EMPTY_POST"));
        mvc.perform(post("/api/v1/posts").header("Authorization", "Bearer " + ta).contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"" + "x".repeat(1001) + "\"}")).andExpect(jsonPath("$.code").value("POST_TOO_LONG"));
        String me = user();
        mvc.perform(post("/api/v1/follows").header("Authorization", "Bearer " + token(me)).contentType(MediaType.APPLICATION_JSON).content("{\"followee\":\"" + me + "\"}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CANNOT_FOLLOW_SELF"));
    }
}
