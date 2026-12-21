# scripts

## The JVM method-size guard

`check_method_size.py` reads a compiled `.class` file and reports the bytecode size of a method,
failing above a threshold below the JVM's hard limit of 65,535 bytes.

It exists because of one method. `AgentPipeline.execute` is a single `channelFlow` lambda, so
everything inside it compiles into one JVM method: `AgentPipeline$execute$1.invokeSuspend`. When
that method crosses 65,535 bytes the compiler reports "Method too large" against a lambda the
author never touched, and nothing in the build says how close it was. On 22 Dec 2026 it measured
65,293 bytes, 242 below the wall.

### Thresholds

| Threshold | When | Why |
| --- | --- | --- |
| 65,400 | #597 only | A temporary tripwire: it failed before the compiler did and printed the real number. Removed once the first extraction landed. |
| 60,000 | current | The real budget. The first extraction took `invokeSuspend` from 65,293 to 50,245 bytes (run 2461), which leaves room under this ceiling instead of against it. |

### What it covers, and what it does not

Two steps run in `android-ci.yml` after the Kotlin compile:

1. `--class-name 'AgentPipeline$execute$1.class' --any-method` measures **every method** in the
   lambda class and fails on the largest. This matters because Kotlin moves a block lifted out of
   `invokeSuspend` into a synthetic method on the same class: measuring `invokeSuspend` alone would
   report an improvement while the code, and the risk, sat in a method nothing watched.
2. `--class-name-prefix 'AgentPipeline$execute$1$'` measures the largest `invokeSuspend` across
   every class whose name starts with that prefix, which is where the lambdas nested inside a
   moved block live. With `--require` it also fails when no such class exists, so a moved build
   path cannot silently switch the guard off.

Not covered: methods on other classes, and methods on the classes of *other* large lambdas in the
pipeline. The guard watches the `execute` lambda and what it splits into, nothing else.

### Running it

```bash
python3 scripts/test_check_method_size.py          # the guard's own tests, no JDK needed
python3 scripts/check_method_size.py \
  --root app/build/tmp/kotlin-classes \
  --class-name 'AgentPipeline$execute$1.class' \
  --any-method --max-bytes 60000 --require
```

A failure prints the method, its size, the guard and the JVM limit. The fix is to move a block out
of the lambda, not to raise the threshold.
