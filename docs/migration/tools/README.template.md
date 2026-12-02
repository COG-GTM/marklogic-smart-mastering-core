# Migration inventory: MarkLogic XQuery to Java, PostgreSQL and OpenSearch

This folder answers one question for this repository: **what is in the MarkLogic modules database, and in what order can it move to a Java service tier on PostgreSQL and OpenSearch?**

Every number on this page is written by `tools/inventory.py` from the source tree. The target-side text (replacements, wave order, reasons) is a recommendation written by hand and kept in the tool's input files. No Java code was written or run for this inventory.

## Today and target

```mermaid
flowchart LR
  subgraph today["Today: logic lives inside MarkLogic"]
    c1["Clients"] --> rest1["MarkLogic REST app server<br/>/v1/resources/sm-*"]
    rest1 --> mods["Modules database<br/>XQuery and JavaScript modules"]
    trg["Database trigger"] --> mods
    mods --> content["Content database<br/>documents, collections, triples,<br/>range indexes, permissions"]
  end
  subgraph target["Target: logic lives in a Java service"]
    c2["Clients"] --> svc["Java service<br/>same /v1/resources/sm-* paths"]
    svc --> pg["PostgreSQL<br/>documents, options, blocks,<br/>audit trail, outbox"]
    svc --> os["OpenSearch<br/>match index"]
    pg --> worker["Outbox worker"]
    worker --> os
    worker --> svc
  end
  today ==> target
```

The right-hand side is the proposed shape, not something that exists in this repository.

## What is in the modules database

| Measure | Value |
|---|---|
| Modules under `src/main` | {{n_modules}} ({{n_xquery}} XQuery, {{n_sjs}} JavaScript) |
| Lines | {{n_lines}} ({{n_code_lines}} code lines) |
| Functions | {{n_functions}} ({{n_public_functions}} public, {{n_private_functions}} private) |
| Entry points (REST resources, REST transforms, trigger module) | {{n_entry_points}} |
| Calls to MarkLogic-only functions | {{n_builtin_calls}} calls to {{n_builtin_distinct}} distinct functions, plus {{n_builtin_named_only}} more that are only named in strings |
| MarkLogic library modules imported | {{n_marklogic_libraries}} |
| Largest module | {{biggest_module}}, {{biggest_module_lines}} lines |
| Non-code files under `src/main` (config, REST metadata, search options) | {{n_config_files}} |

{{block:kind_table}}

MarkLogic-only calls by prefix:

{{block:prefix_table}}

The per-module detail (purpose, public functions, callers, callees, lines, every MarkLogic-only function and construct, tests) is in [INVENTORY.md](INVENTORY.md) and, for machines, [inventory.json](inventory.json).

## How the modules depend on each other

Boxes are areas of the code; arrow labels count module-to-module dependencies. The full per-module graph is in [DEPENDENCIES.md](DEPENDENCIES.md).

{{block:area_graph}}

- **{{n_edges}}** module-to-module dependencies in total. {{most_called_module}} is used by {{most_called_module_callers}} modules.
- **Import cycles:** {{n_cycles}} group of {{n_cycle_modules}} modules that depend on each other in a loop. They cannot be ported one at a time:
{{block:cycle_list}}
- **Run-time dispatch:** {{n_dynamic_sites}} call sites in {{n_dynamic_modules}} modules choose the function to run from options documents or request parameters. The static graph cannot see where those calls go.
- **Per-request state:** {{n_module_level_maps}} module-level map variables act as request-scoped caches.

## What has no clean equivalent

Each MarkLogic feature the script found is mapped to a replacement in [FEATURE-MAPPING.md](FEATURE-MAPPING.md). The script fails if it finds a MarkLogic-only function or construct that has no row there.

{{block:verdict_table}}

The risks, most used first:

{{block:risk_list}}

## Migration waves

An entry point is assigned to a wave by hand; the script then works out which modules and functions each wave needs first. Details, including the function-level split of shared modules, are in [WAVE-PLAN.md](WAVE-PLAN.md).

{{block:wave_graph}}

{{block:wave_table}}

Modules that no entry point reaches: {{n_unassigned_modules}}. They are listed in [WAVE-PLAN.md](WAVE-PLAN.md#modules-no-entry-point-reaches) and need a decision.

## Test coverage

There are {{n_suites}} suites with {{n_test_files}} test files under `src/test/ml-modules/root/test/suites`. The script reads which modules each suite imports, calls over REST, or names by path. This is reach, not line coverage, and the suites were not run.

{{block:coverage_table}}

- Entry points with a suite that sends them a real request over REST: {{n_entry_direct}} of {{n_entry_points}}.
- Entry points where the only REST test sends no parameters and checks the error message: {{n_entry_error_path}} ({{block:error_path_entry_points}}).
- Entry points with no REST test at all: {{n_entry_untested}} ({{block:untested_entry_points}}).
- Library modules that no suite reaches at all: {{block:no_coverage_modules}}.
- Of {{n_library_public_names}} public function names in library modules, {{n_library_public_called}} are called directly by a test. The rest are reached, if at all, through other functions.

The existing suites run inside MarkLogic and call XQuery functions, so none of them can run against a Java service as it is. Even the tests that send REST requests set up their data and options through XQuery, and one of them discovers the endpoints through MarkLogic's own resource listing. The wave plan therefore starts by rewriting the suites as REST-level contract tests that own their setup.

## Files in this folder

| File | What it is | Written by |
|---|---|---|
| `README.md` | This page | script, from `tools/README.template.md` |
| [INVENTORY.md](INVENTORY.md) | Every module and every config file | script |
| [FEATURE-MAPPING.md](FEATURE-MAPPING.md) | MarkLogic feature to Java / PostgreSQL / OpenSearch, with risks | script; replacement text from `tools/feature_map.json` |
| [DEPENDENCIES.md](DEPENDENCIES.md) | Mermaid graphs, cycles, run-time dispatch sites | script |
| [WAVE-PLAN.md](WAVE-PLAN.md) | Waves, reasons, test coverage per module | script; wave assignment from `tools/waves.json` |
| [inventory.json](inventory.json) | All of the above as data | script |
| `tools/inventory.py`, `tools/analyze.py` | The generator and the source scanner | hand |
| `tools/purposes.json` | One-sentence purpose per module | hand, after reading each module |

## Regenerate

```sh
python3 docs/migration/tools/inventory.py          # rewrite the generated files
python3 docs/migration/tools/inventory.py --check  # exit non-zero if they are out of date
```

It needs only Python and its standard library; no MarkLogic server and no network. The script stops with an error if a module has no purpose entry, an entry point has no wave, or a MarkLogic-only function has no mapping row, so the hand-written inputs cannot silently fall behind the code.

## What the script cannot determine

Stated here rather than guessed:

- **Whether the tests pass.** The suites need a running MarkLogic server and were not run. "Tests" on these pages means a suite refers to the module.
- **Where run-time dispatch goes.** Algorithms, collectors, custom actions and collection handlers are named in options documents and request parameters. Only the defaults shipped in this repo are visible. How many custom XQuery or JavaScript modules a real deployment adds is unknown.
- **Who calls MarkLogic directly.** The REST transforms and the search options only make sense with MarkLogic's built-in search and document endpoints. Clients that call those endpoints, or run their own XQuery against the database, do not appear in this repo.
- **What is deployed.** Trigger definitions, roles, document permissions, the values of the `%%NAME%%` deploy tokens, data volume and any index not listed under `src/main/ml-config` are not in `src/main`. The only trigger definitions in the checkout are under `examples/`.
- **A declared package that is not present.** `src/main/ml-modules/root/mlpm.json` declares a dependency on `marklogic-xml-diff`; no module with that name is under `src/main`, and no module imports it.
- **In-process callers.** {{n_example_importers}} files under `examples/` import {{n_example_imported_modules}} of these modules directly instead of calling REST (listed in [DEPENDENCIES.md](DEPENDENCIES.md#in-process-callers-outside-srcmain)). Real applications that do the same are not in this checkout, and the wave plan has no entry point for them.
- **Code outside `src/main`.** `build.gradle` contains inline XQuery that manages credentials with the `sec:` library, and `examples/` contains more modules. Neither is inventoried.
- **Exact semantics.** The scanner is lexical, not an XQuery parser. It strips comments, then matches `prefix:name(` calls, `name#arity` references and QName strings. Functions with the same name and different arity are treated as one for call resolution. Unprefixed calls are resolved only inside their own module. Code inside strings passed to `xdmp:eval` is counted as written. Functions that can be looked up by name at run time are all treated as reachable whatever their arity, so the function-level wave split can overstate what an early wave needs. Line coverage is not measured.
- **Whether the replacements work.** The target column is a recommendation. Scoring parity between MarkLogic and OpenSearch in particular has to be measured on real data before any threshold is trusted.
