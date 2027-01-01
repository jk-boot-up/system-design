# Security

## What is worth protecting

The text of a document, the truth about who wrote what, and the ability to go on working when somebody misbehaves.

## Who may do what

| Action | Owner | Editor | Viewer | Others |
|---|---|---|---|---|
| Read, see cursors | yes | yes | yes | no |
| Write | yes | yes | no | no |
| Share, delete | yes | no | no | no |

The role is read from the database when a connection opens, and again whenever `access_version` of the document has changed. Open sessions look at that number every two seconds. So an access that is taken away ends at most about two seconds later, on every server, even if Redis is down.

## Threats and answers

| Threat | Answer | Checked by |
|---|---|---|
| Somebody writes under the name of another | A site belongs to one user, in the database. Updates for a site of somebody else are refused | `aSiteOfSomebodyElseCannotBeUsed` |
| An edit that breaks everybody's document, because it names letters that do not exist | The server checks each update against its replica before it stores it | `AdmissionTest` |
| Half of a character pair, which becomes garbage in UTF-8 | Refused at the door; the stored form keeps any unit exactly | `halfACharacterPairIsRejected` |
| Script in the text | The page sets text only as text, never as markup. The content security policy allows scripts and connections from our own servers only | browser test runs under that policy |
| Another website opens a socket with the user's rights | There are no cookies, the token is sent by the page itself; `Origin` is checked as well | configuration `EDITOR_ALLOWED_ORIGINS` |
| Tokens in logs | The token travels in the first message and never in the address | `EditorSocket` |
| Flooding | 40 messages a second for each connection; limits on message, update and document size; five seconds to say hello | `MessageBudget`, `Admission.Limits` |
| More connections than the memory can hold | A limit for each server; the next handshake gets 503 | `aFullServerSendsTheNextEditorElsewhere` |
| A client that does not read | A bounded queue, then the connection is closed | `whoReadsTooSlowlyIsNoticedByMessagesAndBySize` |
| Guessing addresses | Random ids of 122 bits, and 404 for everything without access | `rolesHoldForHttpAndForOpenEditors` |

## What a writer can still do

A writer with access can delete the whole text or paste a million letters. The system cannot tell that from work. What helps is a history that can be restored. The deleted text itself is gone from snapshots, and from the log once that is cut. That is good for privacy and bad for recovery; named versions would be the answer.

A writer can also choose counters and parents freely among existing letters. That can place text strangely, but not differently for different readers.

## Not solved here

- **Encryption from end to end.** The server reads the text in order to check edits and write snapshots. A CRDT would allow a server that sees only encrypted updates, but then clients would have to make the snapshots and the checks.
- **Tokens that end early.** A token is valid for twelve hours and is looked at only when the connection opens. Taking a role away works at once; locking a person out everywhere needs the identity provider.
- **Many connections from one address.** That limit belongs into the ingress.
