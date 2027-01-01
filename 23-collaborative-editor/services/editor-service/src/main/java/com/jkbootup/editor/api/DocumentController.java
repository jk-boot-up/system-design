package com.jkbootup.editor.api;

import com.jkbootup.editor.EditorProperties;
import com.jkbootup.editor.api.ApiExceptions.ApiException;
import com.jkbootup.editor.core.Codec;
import com.jkbootup.editor.store.DocumentLoader;
import com.jkbootup.editor.store.DocumentStore;
import com.jkbootup.editor.store.Role;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Documents and who may open them. The text itself changes only through the WebSocket. */
@RestController
@RequestMapping("/api/v1")
class DocumentController {
    record NewDocument(String title, String text) { }

    record DocumentView(UUID id, String title, String owner, long seq, long snapshotSeq, Instant createdAt, Instant updatedAt) {
        static DocumentView of(DocumentStore.Document d) {
            return new DocumentView(d.id(), d.title(), d.owner(), d.headSeq(), d.snapshotSeq(), d.createdAt(), d.updatedAt());
        }
    }

    record Statistics(long seq, long snapshotSeq, int characters, int tombstones, int blocks, int sites, int snapshotBytes) { }

    record NewRole(String role) { }

    record Login(String user) { }

    private final DocumentStore store;
    private final Tokens tokens;
    private final EditorProperties properties;

    DocumentController(DocumentStore store, Tokens tokens, EditorProperties properties) {
        this.store = store;
        this.tokens = tokens;
        this.properties = properties;
    }

    /** For trying things out only; switched off unless EDITOR_DEV_TOKENS is true. */
    @PostMapping("/dev/token")
    Map<String, String> token(@RequestBody Login login) {
        if (!properties.devTokens()) throw new ApiException(HttpStatus.NOT_FOUND, "not-found", "There is nothing here.");
        return Map.of("token", tokens.issue(userName(login.user())));
    }

    @GetMapping("/servers")
    List<String> servers() {
        return properties.publicUrls();
    }

    @PostMapping("/documents")
    ResponseEntity<DocumentView> create(@RequestHeader(value = "Authorization", required = false) String auth,
                                        @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody NewDocument body) {
        String user = user(auth);
        String title = body.title() == null ? "" : body.title().strip();
        if (title.isEmpty() || title.length() > 200) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "bad-title", "A title has 1 to 200 characters.");
        if (key == null || key.isBlank() || key.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "idempotency-key-missing", "Send an Idempotency-Key header of up to 100 characters.");
        }
        if (body.text() != null && body.text().length() > 200_000) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "text-too-long", "A document starts with at most 200,000 characters.");
        }
        DocumentStore.Created c = store.create(user, title, body.text(), key);
        DocumentView view = DocumentView.of(c.document());
        return c.fresh() ? ResponseEntity.created(URI.create("/api/v1/documents/" + view.id())).body(view) : ResponseEntity.ok(view);
    }

    @GetMapping("/documents")
    List<DocumentView> list(@RequestHeader(value = "Authorization", required = false) String auth) {
        return store.visibleTo(user(auth)).stream().map(DocumentView::of).toList();
    }

    @GetMapping("/documents/{id}")
    DocumentView get(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID id) {
        role(id, user(auth));
        return DocumentView.of(store.find(id).orElseThrow(DocumentController::noDocument));
    }

    @GetMapping(value = "/documents/{id}/text", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    ResponseEntity<String> text(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID id) {
        role(id, user(auth));
        DocumentLoader.Loaded l = DocumentLoader.load(store, id);
        return ResponseEntity.ok().eTag("\"" + l.seq() + "\"").body(l.replica().text());
    }

    @GetMapping("/documents/{id}/statistics")
    Statistics statistics(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID id) {
        role(id, user(auth));
        DocumentLoader.Loaded l = DocumentLoader.load(store, id);
        var doc = l.replica().doc();
        return new Statistics(l.seq(), l.snapshotSeq(), doc.length(), doc.tombstones(), doc.blockCount(), l.replica().versions().size(), Codec.encode(l.replica()).length);
    }

    @DeleteMapping("/documents/{id}")
    ResponseEntity<Void> delete(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID id) {
        owner(id, user(auth));
        store.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/documents/{id}/members/{member}")
    ResponseEntity<Void> share(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID id, @PathVariable String member,
                               @RequestBody NewRole body) {
        String user = user(auth);
        owner(id, user);
        String other = userName(member);
        if (other.equals(user)) throw new ApiException(HttpStatus.CONFLICT, "owner-stays", "The owner keeps the document.");
        Role role = switch (body.role() == null ? "" : body.role().toLowerCase(Locale.ROOT)) {
            case "viewer" -> Role.VIEWER;
            case "editor" -> Role.EDITOR;
            default -> throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "bad-role", "A role is viewer or editor.");
        };
        store.setRole(id, other, role);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/documents/{id}/members/{member}")
    ResponseEntity<Void> unshare(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable UUID id, @PathVariable String member) {
        String user = user(auth);
        owner(id, user);
        if (member.equals(user)) throw new ApiException(HttpStatus.CONFLICT, "owner-stays", "The owner keeps the document.");
        store.setRole(id, member, null);
        return ResponseEntity.noContent().build();
    }

    private String user(String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7) : null;
        return tokens.user(token).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "not-signed-in", "Send a valid bearer token."));
    }

    /** Who has no access learns no more than who asks for a document that does not exist. */
    private Role role(UUID id, String user) {
        return store.role(id, user).orElseThrow(DocumentController::noDocument);
    }

    private void owner(UUID id, String user) {
        if (role(id, user) != Role.OWNER) throw new ApiException(HttpStatus.FORBIDDEN, "owner-only", "Only the owner may do this.");
    }

    private static ApiException noDocument() {
        return new ApiException(HttpStatus.NOT_FOUND, "no-such-document", "There is no such document, or it is not shared with you.");
    }

    private static String userName(String name) {
        String n = name == null ? "" : name.strip();
        if (!n.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._-]{0,39}")) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "bad-user", "A user name has 1 to 40 letters, digits, spaces, dots, dashes or underscores.");
        return n;
    }
}
