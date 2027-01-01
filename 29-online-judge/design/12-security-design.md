# Security design

## What is protected, and from whom

| Worth protecting | From |
|---|---|
| The host and the network behind it | A program that breaks out |
| Expected answers and hidden inputs | A program that reads or carries them out |
| Other people's programs and verdicts | A program that leaves something behind for the next one |
| Capacity | A program or a person who takes everything |
| The board | Forged results, a stolen runner token, copied programs |

The assumption: every submission is an attack, and sooner or later one wall fails. So each attack must meet more than one.

## The walls of the sandbox

```mermaid
flowchart TB
  P[Program] --> U[Own user without rights<br/>no capability, no new privileges]
  U --> S[System call filter<br/>an allow list]
  S --> L[Limits for the process<br/>time, tasks, files, addresses]
  L --> C[Limits for the container<br/>memory, processes, processor]
  C --> N[Namespaces<br/>no network, no shared memory, own process tree]
  N --> R[Read-only file system]
  R --> K[Kernel of the virtual machine]
```

| Attack | Sample in `src/test/resources/attacks` | Stopped by | And if that failed |
|---|---|---|---|
| Processes without end | `spawner.py`, `Threads.java` | 64 tasks for the user | 160 tasks for the container |
| Leaves a process behind | `orphan.py` | Kill of the whole user after every run | Supervisor ends if anything survives; the container restarts |
| Takes all memory | `memory_hog.py`, `MemoryHog.java` | Watch on resident memory; Java heap limit | Container limit; the kernel takes the submission before the supervisor |
| Never ends | `endless_loop.py`, `sleeper.py` | Processor time and clock, checked every 15 ms | Kernel limit in whole seconds |
| Floods the output | `output_flood.py` | Counted while it is read, nothing is stored | |
| Uses the network | `network.py` | The filter knows no internet socket | There is no network interface |
| Reads private files | `read_files.py` | File modes, another user | There is nothing to find: no answers, no secrets |
| Writes for the next one | `write_anywhere.py` | Read-only root, no writable folder at all | The folder is wiped between programs |
| Stops the supervisor | `signals.py` | Another user | The agent notices and gives the task back |
| Wants more rights | `rights.py` | No capability, no new privileges | No set-user-id file in the image, no user namespaces |
| Attacks the compiler | `CompileBomb.java` | The compiler runs in the same cage with its own limits | |

The samples are small and bounded: a spawner stops at 200, a hog at one gigabyte. They run only inside the container, in `ContainmentIT` and in `./run.sh attack`, and after each one an honest program must pass.

## Details that are easy to miss

- **`/dev/shm` and `/dev/mqueue`** can be written by everybody in an ordinary container, although the root is read-only. A submission could leave data there for an accomplice. `ipc: none` removes the one; an unwritable mount covers the other; the filter refuses
  System V memory and queues.
- **The task limit belongs to the user, on the whole machine.** The kernel adds up the processes of a user over all containers that share its user namespace. Two sandboxes with the same user id would take each other's share, so each has its own.
- **The root user stays, without its power.** The supervisor is user 0 but holds only "set user id" and "set group id". It cannot read a file that the mode forbids, change an owner or signal another user. It kills a submission by starting a kill as that user.
- **An explicit filter.** Some Docker installations, Docker Desktop among them, start containers without the usual system call filter. This one names its own.
- **The supervisor checks its cage** when it starts and refuses to work when a wall is missing. A forgotten line in a deployment file is a more likely accident than a kernel fault.

## The rest of the system

- **People** carry a signed token with an end. Somebody else's submission answers 404, like one that does not exist.
- **Agents** share one secret. A stolen one allows forged verdicts, so it exists only in the agent, never in the sandbox. The next step in production is a token for each runner that lives for an hour.
- **Hidden tests**: only the verdict and the times are shown. A patient attacker can still carry out about one bit per submission through the verdict; the limit on waiting submissions makes that slow, and contests use fresh tests.
- **Copies**: programs are compared by fingerprints of their structure. The report is a hint for a person, never an automatic punishment.
- **Local shortcuts**, to be switched off elsewhere: `JUDGE_DEV_TOKENS=true` lets anybody take any name, and passwords stand in `compose.yaml`.

## What remains

All submissions share the kernel of the machine. A fault in one of the allowed system calls could open the container. That is the reason for gVisor in the production overlay and for runner nodes that hold nothing else. Also, programs can measure shared hardware (caches, timing); one core for each sandbox and no secrets
nearby are the answer here.
