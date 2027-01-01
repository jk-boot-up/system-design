package com.jkbootup.leaderboard.api;

import com.jkbootup.leaderboard.LeaderboardProperties;
import com.jkbootup.leaderboard.api.Views.BoardView;
import com.jkbootup.leaderboard.api.Views.NeighboursView;
import com.jkbootup.leaderboard.api.Views.RankView;
import com.jkbootup.leaderboard.api.Views.SubmissionView;
import com.jkbootup.leaderboard.api.Views.TopView;
import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.core.SignedTokens;
import com.jkbootup.leaderboard.service.ApiException;
import com.jkbootup.leaderboard.service.BoardService;
import com.jkbootup.leaderboard.service.BoardService.Mode;
import com.jkbootup.leaderboard.service.ScoreService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class LeaderboardController {
    static final String PLAYER = "[A-Za-z0-9_-]{1,40}";

    record TokenRequest(@NotNull @Pattern(regexp = PLAYER) String player) {}
    record ScoreRequest(@NotBlank String runToken, @NotNull @Min(0) @Max(2147483647) Long score) {}
    record ReviewRequest(@NotNull Boolean approve) {}

    private final ScoreService scores;
    private final BoardService boards;
    private final SignedTokens tokens;
    private final LeaderboardProperties props;
    private final Clock clock;

    LeaderboardController(ScoreService scores, BoardService boards, SignedTokens tokens, LeaderboardProperties props, Clock clock) {
        this.scores = scores;
        this.boards = boards;
        this.tokens = tokens;
        this.props = props;
        this.clock = clock;
    }

    // ---- players ----

    /** Stands in for a sign-in service, on a developer's computer only. */
    @PostMapping("/dev/token")
    Map<String, String> devToken(@Valid @RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "not-found", "Not available here");
        return Map.of("token", tokens.issue("player", r.player(), props.tokenTtl()));
    }

    @PostMapping("/runs")
    ResponseEntity<ScoreService.Run> startRun(@RequestHeader(value = "Authorization", required = false) String auth) {
        return ResponseEntity.status(201).body(scores.startRun(caller(auth)));
    }

    /** 201: counted. 202: taken, but waiting for a review. 200: this run was handed in before, here is what became of it. */
    @PostMapping("/scores")
    ResponseEntity<SubmissionView> submit(@RequestHeader(value = "Authorization", required = false) String auth, @Valid @RequestBody ScoreRequest r) {
        ScoreService.Outcome o = scores.submit(caller(auth), r.runToken(), r.score());
        int status = o.replayed() ? 200 : o.submission().status().equals("QUARANTINED") ? 202 : 201;
        // The player is not told which rule was broken: that would be a manual for the next attempt.
        SubmissionView v = SubmissionView.of(o);
        return ResponseEntity.status(status).body(new SubmissionView(v.runId(), v.player(), v.score(), v.acceptedAt(), v.status(), null, v.improvedBoards()));
    }

    // ---- boards, open to everybody ----

    @GetMapping("/boards")
    List<BoardView> open() { return BoardWindows.at(clock.instant()).stream().map(this::view).toList(); }

    private BoardView view(BoardWindow b) {
        var players = boards.players(b);
        return new BoardView(b.id(), b.kind().name(), b.start(), b.end(), players.isPresent() ? players.getAsLong() : null);
    }

    @GetMapping("/boards/{board}/top")
    ResponseEntity<TopView> top(@PathVariable String board, @RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit,
                                @RequestParam(defaultValue = "0") @Min(0) @Max(900) int offset) {
        // One second in browsers and at the edge: a million people watching are then one request per second and edge location.
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(1)).cachePublic()).body(TopView.of(boards.top(boards.board(board), offset, limit)));
    }

    @GetMapping("/boards/{board}/players/{player}")
    RankView rank(@PathVariable String board, @PathVariable @Pattern(regexp = PLAYER) String player, @RequestParam(defaultValue = "auto") @Pattern(regexp = "auto|exact|approx") String rank) {
        return RankView.of(boards.rank(boards.board(board), player, Mode.valueOf(rank.toUpperCase())));
    }

    @GetMapping("/boards/{board}/players/{player}/neighbours")
    NeighboursView neighbours(@PathVariable String board, @PathVariable @Pattern(regexp = PLAYER) String player, @RequestParam(defaultValue = "3") @Min(1) @Max(25) int radius) {
        return NeighboursView.of(boards.around(boards.board(board), player, radius));
    }

    // ---- moderators ----

    @GetMapping("/admin/reviews")
    List<SubmissionView> reviews(@RequestHeader(value = "Authorization", required = false) String auth) {
        admin(auth);
        return scores.waitingForReview().stream().map(s -> SubmissionView.of(s, List.of())).toList();
    }

    @PostMapping("/admin/reviews/{runId}")
    SubmissionView review(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID runId, @Valid @RequestBody ReviewRequest r) {
        admin(auth);
        return SubmissionView.of(scores.review(runId, r.approve()));
    }

    @PostMapping("/admin/players/{player}/ban")
    Map<String, Object> ban(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable @Pattern(regexp = PLAYER) String player) {
        admin(auth);
        return Map.of("player", player, "removedFromBoards", scores.ban(player));
    }

    private String caller(String auth) {
        String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null;
        return tokens.open("player", token).orElseThrow(() -> new ApiException(401, "sign-in-required", "A valid bearer token is needed"));
    }

    private void admin(String auth) {
        if (!props.admins().contains(caller(auth))) throw new ApiException(403, "moderators-only", "Only moderators may do this");
    }
}
