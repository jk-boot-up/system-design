# Sequences

## A program with ten tests on two runners

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-program-with-ten-tests-on-two-runners.dark.svg">
  <img alt="A program with ten tests on two runners diagram" src="diagrams/sequence-diagrams--a-program-with-ten-tests-on-two-runners.light.svg">
</picture>

Three details carry the weight here:

- The submission and its compile task are written in **one transaction**, before the person gets the 202. There is no moment in which a program is accepted but not queued.
- Agent 2 is faster and reports first, but tests 1–5 are still open. A failure there would be the lower test, and the lowest failing test decides. So the service waits. In the opposite case, when tests 1–5 fail first, the open tasks behind them are cancelled, because nothing they find can change the verdict.
- The signals only save waiting time. If one is lost, the next look into the table finds the work anyway; the table is the truth.

## A runner falls silent

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-runner-falls-silent.dark.svg">
  <img alt="A runner falls silent diagram" src="diagrams/sequence-diagrams--a-runner-falls-silent.light.svg">
</picture>

Without the attempt number the late result would be taken, and the submission could get its results from two different runs. The number is the fence. The old tag matters too: the task goes back to its old place in the order and not to the end, so the person does not pay for the broken runner. A task that has used up its attempts is not queued again, because a program that takes down every runner must not travel through the whole fleet.

## Inside the sandbox: one test

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--inside-the-sandbox-one-test.dark.svg">
  <img alt="Inside the sandbox: one test diagram" src="diagrams/sequence-diagrams--inside-the-sandbox-one-test.light.svg">
</picture>

The supervisor reports **facts**, such as a stop reason and a processor time; the agent outside turns them into a verdict. The expected answers never enter the sandbox, so a program cannot find them there.

The last kill also happens after a normal end. A program may have left a child behind, and the next submission must not find it.
