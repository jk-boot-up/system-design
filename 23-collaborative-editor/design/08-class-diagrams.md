# Classes

## The core, without any framework

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-core-without-any-framework.dark.svg">
  <img alt="The core, without any framework diagram" src="diagrams/class-diagrams--the-core-without-any-framework.light.svg">
</picture>

`BlockTree` knows the order of the runs and nothing about names. `SequenceDoc` knows the rules of the tree of letters. `Replica` adds what has been seen. Each can be tested without the next.

## Around it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--around-it.dark.svg">
  <img alt="Around it diagram" src="diagrams/class-diagrams--around-it.light.svg">
</picture>

A session takes its clock, its store and its bus from outside, and one turn of its loop is a method. That is why the tests can put a failure exactly between "committed" and "told".
