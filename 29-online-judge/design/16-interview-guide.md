# Interview guide

How to lead a 45-minute conversation about an online judge, with answers that this folder can back up.

## Questions to ask at the start

| Ask | Because | Assumption here |
|---|---|---|
| Who writes the programs: employees, pupils, the whole internet? | It decides the strength of the cage | The whole internet, some of it hostile |
| Practice, contests, or both? | Contests mean sharp peaks and a board | Both; the contest sets the size |
| How many people, how many programs each? | The estimate | 20 000 people in a contest of two hours, 5 programs each |
| How long may a verdict take? | The number of machines | 20 seconds of waiting at most |
| Which languages? | Start times, limits, size of the image | Java and Python |
| Must the same program always get the same verdict? | Noise, repeated runs, core for itself | Yes, as far as physics allows |
| Is a login, a forum, an editor part of it? | Keeps the scope small | No |

## A plan for 45 minutes

| Minutes | Do |
|---|---|
| 0–5 | Questions, and say aloud: "the input is hostile code, so I will spend most of the time on isolation" |
| 5–10 | Estimate: the peak, the work of one submission, the number of runners |
| 10–18 | Draw: API, queue, runners, store, board. Follow one submission through it |
| 18–30 | Go deep into the cage: list attacks, name the wall for each, say what happens if it fails |
| 30–38 | Failures: a runner dies, a program kills runners, a result comes late. Then fairness |
| 38–43 | Growth and noisy machines |
| 43–45 | What you would build next, and what you are least sure of |

## The estimate

- 20 000 people × 5 programs = 100 000 submissions in 7 200 seconds: **14 a second** on average. People hurry at the start and at the end, so plan for three times that: **42 a second**.
- One submission is one compilation and ten tests. Take 4 seconds of one core for it. The small programs here need well under one second in all, but contests have more tests and programs that use their limits.
- 42 × 4 = **168 runners** keep up with the peak. If the waiting time may be 20 seconds, a short peak may queue and about 100 are enough, but a contest is the wrong moment to save.
- Store: 100 000 × 4 KB = 400 MB for a contest. The store is not the problem. The machines are, and the isolation.

Say the conclusion: *few requests, much computing for each, hostile input.* That is unusual, and it leads the design.

## The central trade-off

**Isolation against cost and speed.** A process is cheap and weak; a container is cheap and shares the kernel; gVisor adds a second kernel and slows system calls; a microVM is strong and needs hardware support. A good answer does not stop at "I use Docker". It names what Docker leaves open (the kernel, the network, writable shared memory, the
number of processes) and closes each. Here: a container with nine walls, gVisor in production, own nodes, and nothing worth stealing inside.

## Deep dives

**How do you run a program without network, if the runner needs the network?**
Two containers. The agent has the network and never starts a program. The sandbox has none and gets its work over a socket file. The expected answers stay with the agent.

**How do you stop a program that keeps starting processes?**
The kernel counts tasks for each user and refuses the sixty-fifth. Cleaning up is the harder half: a loop over process ids races with the program. Send the signal to all processes of that user in one call, count, and repeat until the count is zero. If it never gets there, throw the sandbox away.

**How do you measure time fairly?**
Processor time and not wall time; one program for each core; a generous clock for programs that sleep; a repeated run for a near miss, with the best time counting, because noise only ever adds.

**How do you share tests among machines and keep one verdict?**
Define it without time: the verdict of the lowest failing test. Then the order of finishing cannot matter. A failure cancels what lies above and waits for what lies below.

**How do you keep one person from filling the queue?**
Fair queueing with a virtual start time for each person: two lines of arithmetic and one sorted index. Weights replace priority classes, and nothing starves.

**What if a runner dies?**
A lease with heartbeats, and an attempt number. The lease brings the task back. The number keeps the sleeper from overwriting the work of its successor.

**What if the program is the reason that runners die?**
Count the attempts. After three, answer "internal error", charge nothing, and wake a person. Without that limit one program stops the fleet.

**How do you choose the number of runners?**
Waiting tasks × seconds for a task ÷ promised waiting time, plus the busy ones. Not processor load: it is 100 % at every length of the queue. Raise the number before a contest that is in the calendar; machines take a minute to arrive.

## Follow-up questions

| Question | Answer |
|---|---|
| Why no message broker? | A few dozen submissions a second fit into a table, and the order must change with each arrival, which brokers do not offer |
| Why not serverless functions? | They give good isolation, but short limits, noisy timing and little control over memory and system calls. For practice they can be a good start |
| Where can hidden tests leak? | Through error output, so it is shown only for samples; through the verdict, one bit at a time, so attempts are limited |
| How do you correct a wrong test during a contest? | Test data is named by its hash; correct it, judge all submissions again as a new generation, rebuild the board from the submissions |
| How does the board stand up to 100 000 viewers? | Each node computes it once a second and gives everybody the same copy; in front of it a cache for one second. The freeze is a second set of columns |
| How do you judge a program that talks to the judge? | Start the partner program in the sandbox of its own and join both by pipes. Both are limited, and the time of each is measured |
| How do you add a language? | A compile command, a run command, a time factor and an image. Measure known solutions before people see it |
| What breaks at ten times the size? | Runners are independent and only cost money. The queue table is next; split it by contest |
| How do you know that the cage still holds after an update? | Hostile samples run in the real image with every build, and the supervisor inspects its cage at every start |

## Common mistakes

- Running the program inside the API server "for now".
- Mounting the Docker socket into the container that runs programs.
- Saying "timeout" and forgetting memory, processes, output, files, shared memory and the compiler.
- Measuring wall time and then wondering about verdicts that change from evening to evening.
- Trusting the exit code alone: a full Java heap, a signal and a wrong answer look alike without a closer look.
- Counting up the board on every verdict. A repeated message then gives points twice.
- Letting the first runner that reports a failure decide.
- Spending thirty minutes on the editor and the user profile.

## What makes an answer strong

It treats the program as an attacker from the first minute, gives a wall and a second wall for each attack, and defines the verdict so that no race can change it. It has numbers, and it says which wall it trusts least. Here that is the shared kernel.
