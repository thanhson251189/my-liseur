# Inference Facade & Beam Search Decoding

<cite>
**Referenced Files in This Document**
- [MoxhiOnnxTranslator.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt)
- [MoxhiBeamSearch.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt)
- [MoxhiConfig.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt)
- [MoxhiTokenizer.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt)
- [MoxhiContext.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt)
- [MoxhiPreferences.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt)
- [MoxhiTranslationService.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt)
- [MoxhiSettingsRows.kt](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiSettingsRows.kt)
- [Moxhi60Check.java](file://hack/reproducer/moxhi60check/Moxhi60Check.java)
- [MergedProbe.java](file://hack/reproducer/moxhi60check/MergedProbe.java)
- [moxhimt.md](file://docs/fork/moxhimt.md)
</cite>

## Table of Contents
1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Dependency Analysis](#dependency-analysis)
7. [Performance Considerations](#performance-considerations)
8. [Troubleshooting Guide](#troubleshooting-guide)
9. [Conclusion](#conclusion)

## Introduction

`MoxhiOnnxTranslator` is the inference facade for the MoxhiMT fork: it wraps a pair of downloaded ONNX sessions, runs the encoder exactly once per sentence, and decodes Vietnamese token by token with beam search. `MoxhiBeamSearch` holds the beam bookkeeping, while `MoxhiConfig` carries only the numeric fields the runtime needs from `config.json`. The whole module lives under `app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/`, alongside the tokenizer, context splitter, preference store, model download/store, glossary polish layer, and the reader hook that plugs it into the upstream translation API.

The defining behaviour of this code path is **translation per sentence**, not per paragraph. The models were trained on short Chinese–Vietnamese sentence pairs, the decoder can attend to at most `maxPositionEmbeddings = 512` positions at once, and long passages would therefore lose their tail segments. The upstream app already cuts pages into sentences and caches results per sentence, so errors are isolated anyway — a failing sentence retranslates without redoing successful ones. The accepted trade-off is lost cross-sentence cohesion, which matters mostly for pronoun reference in Chinese where the subject is frequently dropped. Context joining (`contextWindow`) mitigates that locally; the default is off, and the device benchmark table confirms it costs roughly double latency plus an extra decode when the joint reply does not split back cleanly.

This document walks through the per-sentence pipeline, the two graph topologies discovered at runtime, joint-source handling and the retry-after-context-mismatch fallback, the facade’s thread discipline and failure modes, and the performance numbers observed on Samsung SM-G991B.

## Project Structure

The relevant files fall into three layers:

- **Inference:** `MoxhiOnnxTranslator`, `MoxhiBeamSearch`, `MoxhiConfig`, `MoxhiTokenizer`.
- **Orchestration:** `MoxhiContext` (splitting and tail extraction), `MoxhiPreferences` (user switches, including `contextWindow`), `MoxhiTranslationService` (caching, retry, session lifetime), and `MoxhiSettingsRows` (UI surface).
- **Verification:** `hack/reproducer/moxhi60check/Moxhi60Check.java` inspects each exported graph’s inputs/outputs and tokenizer metadata; `hack/reproducer/moxhi60check/MergedProbe.java` re-runs the merged graph through an independent Kotlin/JNI implementation to confirm whether the merged family or the split family produced correct output with one shared tokenizer.

```mermaid
graph TB
    subgraph "API boundary"
        Service["MoxhiTranslationService"]
        Settings["MoxhiSettingsRows"]
    end

    subgraph "Inference facade"
        Facade["MoxhiOnnxTranslator"]
        Beam["MoxhiBeamSearch"]
        Config["MoxhiConfig"]
    end

    subgraph "Input / output helpers"
        Tokenizer["MoxhiTokenizer"]
        Context["MoxhiContext"]
        Preferences["MoxhiPreferences"]
    end

    subgraph "ONNX graph families"
        Encoder["encoder *.onnx"]
        DecoderMerged["decoder*.onnx<br/>merged topology"]
        DecoderSplit["decoder_model.onnx<br/>split topology"]
    end

    Service --> Facade
    Facade --> Beam
    Facade --> Tokenizer
    Facade --> Config
    Facade --> Encoder
    Facade --> DecoderMerged
    Facade --> DecoderSplit
    Context --> Facade
    Preferences --> Service
    Settings --> Service
```

**Diagram sources**
- [MoxhiOnnxTranslator.kt:30-70](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L30-L70)
- [MoxhiBeamSearch.kt:1-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L1-L81)
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiTokenizer.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L1-L165)
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiTranslationService.kt:174-271](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L174-L271)

**Section sources**
- [MoxhiOnnxTranslator.kt:1-363](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L1-L363)
- [moxhimt.md:1-60](file://docs/fork/moxhimt.md#L1-L60)

## Core Components

### MoxhiOnnxTranslator

A single translator instance owns the `OrtEnvironment`, a shared `SessionOptions`, one `Encoder` session, one `Decoder` session, the tokenizer, and the `MoxhiConfig`. Two properties are computed at construction by inspecting the decoder’s real input names:

| Property | Meaning | Value source |
|---|---|---|
| `cacheBranch` | The decoder asks for `use_cache_branch` | `decoder.inputNames.contains("use_cache_branch")` |
| `wantsEncoderMask` / `wantsDecoderMask` | Whether the decoder expects its attention masks | Input-name probe |
| `stepInputName` | Prefix tensor name for the current step | `decoder_input_ids` if present, else `input_ids` |
| `logitsWidth` | Column count the decoder emits | `keepIds?.size ?: config.vocabSize` |
| `outputEosId` | Index into the emitted columns that means stop | Position of `config.eosId` inside `keepIds`, otherwise `config.eosId` |

`open(...)` applies `ALL_OPT`, loads both sessions, and closes any partially created handle if construction fails. `translate(text, context, isCancelled)` is `synchronized(lock)`, so a page translating sentence-by-sentence never starts two model sessions simultaneously.

The public method implements the following policy:

1. If `isCancelled()` is true immediately, throw `CancellationException` before building tensors.
2. Build `passage = boundToPositions(tokenizer.encode(text), config.maxPositionEmbeddings, config.eosId)` — capped at `maxPositionEmbeddings − 1` tokens plus EOS.
3. Try `jointSource(context, passage)`. If non-null, run the joint sequence, decode, and hand the decoded string plus `joint.parts` to `MoxhiContext.tail(...)`. If that returns a value, log the joint timing and return it.
4. Otherwise decode the passage alone and log it.

Two log lines are emitted per sentence under tag `moxhi-run`: `set=… ms=… src=… ctx=… joint=… rssKb=…` in debug builds, omitting RSS when `BuildConfig.DEBUG` is false.

### MoxhiBeamSearch

A pure-Kotlin beam scorer with no ONNX state. `MoxhiBeam.tokens` stores the generated id list and `score` stores cumulative log-probability. `normalizedScore()` divides by `(tokens.size + 1)^ALPHA` with `ALPHA = 0.6f`, which penalises long hypotheses so the shortest finished hypothesis wins when several have similar likelihood — the normalisation the author prescribes.

The exported members are:

| Member | Signature | Behaviour |
|---|---|---|
| `logSoftmax(logits)` | `FloatArray -> FloatArray` | Stable log-softmax subtracting `max` first |
| `topK(values, count)` | `FloatArray × Int -> List<Int>` | Selection-sort variant keeping the `count` largest values, best first |
| `expand(live, logitsPerBeam, beamWidth, eosId)` | `Pair<List<MoxhiBeam>, List<MoxhiBeam>>` | Extends every live beam by its best `beamWidth` tokens; beams ending in `eosId` move to `finished` |
| `best(hypotheses)` | `List<MoxhiBeam>?` | Hypothesis with highest normalized score |

The call site passes `beamWidth == 1` for `HachimiMT-60-QT` and `BEAM_WIDTH == 4` otherwise. With width 1 the loop breaks as soon as the first hypothesis finishes, which avoids the repetition problem documented below. Width 4 was historically the author default but caused repeated tails on these weight exports unless normalised correctly; greedy is the safest baseline.

### MoxhiConfig

Reads exactly the fields needed to build shapes and stop conditions:

| Field | JSON key | Default | Use |
|---|---|---|---|
| `padId` | `pad_token_id` | `0` | Decoder start id when the model has none |
| `bosId` | `bos_token_id` | `1` | Reserved by the config shape |
| `eosId` | `eos_token_id` | `2` | Stop token; also checked against `trim_meta.json` |
| `decoderStartId` | `decoder_start_token_id` | `padId` | First prefix id appended at generation |
| `decoderLayers` | `decoder_layers` | `2` | Drives `pastInputNames` length |
| `decoderHeads` | `decoder_attention_heads` | `8` | Cache row dimension |
| `dModel` | `d_model` | `448` | Divided by heads for head dimension |
| `maxPositionEmbeddings` | `max_position_embeddings` | `512` | Source cap and joint-source budget |
| `vocabSize` | `decoder_vocab_size` or `vocab_size` | `24000` | Full-vocabulary graph output width |

`headDim = dModel / decoderHeads` is computed lazily because it is derived rather than declared in the export’s schema.

### MoxhiContext

`RESERVE = 8` is the number of positions reserved for the answer-side of a joint source. A joint source landing exactly on the 512-cap has been observed shifting attention off the last real token, so the buffer is held even though the answer itself occupies output positions.

`sentences(text)` splits on terminators `。！？.!?…` while preserving a trailing closer such as `"，’)）»」』` attached to that terminator, skips initial blanks, drops decimal dots inside numbers, and stops at `MAX_PARTS = 64`.

`tail(reply, parts)` is the rejection gate that drives the retry path:

- Split `reply` into parts; if the count differs from `parts`, return `null` (model refused joint input or merged sentences).
- Trim the last part.
- Require at least one letter/digit.
- Require it ends on a terminator past closing symbols.

Only when all checks pass is the last part returned as the translated sentence. Any other outcome signals “ask for the sentence alone”.

### MoxhiPreferences

`MoxhiPreferences.contextWindow` defaults to `false`. Its setter writes the `mymoxhimt` private preferences file and updates a singleton `MutableStateFlow` so the settings screen, translation sheet, and reader observe the toggle immediately without a global store. Setting it changes the cache identity suffix (`-ctx1` when on, empty when off) so cached results built without context are never served again after the switch. `moxhimit-settings` covers the surrounding UI rows and the confirmation dialog that requests a full page re-translate on model change.

**Section sources**
- [MoxhiOnnxTranslator.kt:30-140](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L30-L140)
- [MoxhiBeamSearch.kt:1-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L1-L81)
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)

## Architecture Overview

The translator supports two exported graph topologies detected purely from the decoder’s real input/output names. There is no hardcoded model brand lookup beyond the caller passing the right graph filenames:

```mermaid
flowchart TD
    Start(["open(encoderFile, decoderFile)"]) --> Opt["Apply ALL_OPT SessionOptions"]
    Opt --> LoadEnc["Load encoder session"]
    LoadEnc --> LoadDec["Load decoder session"]
    LoadDec --> Probe{"Does decoder expose<br/>\"use_cache_branch\"?"}
    Probe -->|Yes| Merged["Merged topology:<br/>use_cache_branch + past_key_values.*<br/>MoxhiMT-30 / MOXHI60 / HACHIMI30"]
    Probe -->|No| Split["Split topology:<br/>decoder_input_ids + encoder image,<br/>no cache inputs<br/>HachimiMT-60-QT"]
    Merged --> WidthFull["logitsWidth = vocabSize"]
    Split --> KeepIds["Load keep_ids from trim_meta.json<br/>logitsWidth = keep_ids.length"]
    WidthFull --> Ready(["MoxhiOnnxTranslator"])
    KeepIds --> Ready
```

**Diagram sources**
- [MoxhiOnnxTranslator.kt:60-75](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L60-L75)
- [MoxhiOnnxTranslator.kt:201-260](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L201-L260)
- [MoxhiConfig.kt:14-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L14-L39)

At runtime the two families differ in four places:

| Aspect | Merged family | Split family |
|---|---|---|
| Decoders loaded | `decoder*.onnx` | `decoder_model.onnx` |
| Prefix input | `input_ids` | `decoder_input_ids` |
| Cache inputs | `use_cache_branch` plus `past_key_values.*` pairs | None |
| Output width | Full vocabulary size | Trimmed `keep_ids` column set |
| Shape guard | No explicit column-count constraint | Requires `eosId` present inside `keep_ids` |

Both families receive the encoder’s `last_hidden_state` as `encoder_hidden_states` and reuse the same attention mask passed to the encoder. The split decoder additionally receives the encoder image directly and performs its own encoding implicitly.

**Section sources**
- [MoxhiOnnxTranslator.kt:30-75](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L30-L75)
- [Moxhi60Check.java:1-62](file://hack/reproducer/moxhi60check/Moxhi60Check.java#L1-L62)
- [moxhimt.md:60-130](file://docs/fork/moxhimt.md#L60-L130)

## Detailed Component Analysis

### Per-sentence translation pipeline

The pipeline begins outside the facade, with `MoxhiTranslationService.translate(passage, context)`. It reads `preferences.contextWindow.value`; when enabled it forwards the preceding window as the `context` argument, otherwise passes `null`. It then invokes `translator().translate(...)`, reusing a long-lived session when the active set matches the current selection and opening a separate temporary session otherwise. Cancellation propagates through `isCancelled` and is polled at the entry point of `translate` and inside the decoding loop.

```mermaid
sequenceDiagram
    participant Reader as "Reader / WebNovel caller"
    participant Service as "MoxhiTranslationService"
    participant Pref as "MoxhiPreferences"
    participant Translator as "MoxhiOnnxTranslator"
    participant Token as "MoxhiTokenizer"
    participant Enc as "Encoder ONNX"
    participant Dec as "Decoder ONNX"
    participant Beam as "MoxhiBeamSearch"

    Reader->>Service: translate(passages, contexts[])
    Service->>Pref: contextWindow.value
    alt context enabled
        Service-->>Pref: "-ctx1" identity
        Service->>Translator: translate(text, context)
    else context disabled
        Service->>Translator: translate(text, null)
    end
    Translator->>Token: encode(text)
    Translator->>Translator: boundToPositions(cap 511 + EOS)
    opt joint input fits position budget
        Translator->>Token: decode(run(joint))
        Translator->>MoxhiContext: tail(decoded, parts)
        alt tail validates
            Translator-->>Service: joined sentence only
        else tail rejected
            Translator->>Token: decode(run(passage))
            Translator-->>Service: standalone translation
        end
    else joint unavailable
        Translator->>Token: decode(run(passage))
        Translator-->>Service: standalone translation
    end
    Note over Enc,Dec: Encoder runs once; decoder recomputes full prefix at each step
```

**Diagram sources**
- [MoxhiTranslationService.kt:174-271](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L174-L271)
- [MoxhiOnnxTranslator.kt:95-135](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L95-L135)
- [MoxhiContext.kt:50-85](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L50-L85)

Key design notes visible in this flow:

- `boundToPositions(ids, 512, eosId)` caps at 511 source tokens plus `</s>`. Nothing beyond that reaches the encoder, so overflow cannot corrupt `last_hidden_state`.
- `jointSource` budgets `config.maxPositionEmbeddings - passage.size - RESERVE`, greedily appending earlier sentences until the budget fills. Encoding uses `addEos = false` for the leading sentences so they form one uninterrupted prefix; `passage` keeps its original EOS because cutting it would remove the answer-bearing subject instead of the trailing echo text.
- `run(sourceIds, isCancelled)` throws early on cancellation rather than allocating tensors first, which avoids leaking large `ShortBuffer` cells for abandoned work.

#### Why the KV-cache branch was discarded

The merged decoder accepts `use_cache_branch` plus `past_key_values.{layer}.{key|value}.{encoder|decoder}`. Empty tensors are supplied to satisfy required inputs, but the branch is intentionally skipped:

1. A previous FP32 `DanVP/MoxhiMT-30-onnx` export produced corrupted encoder-key-value shapes, specifically a decoder-KV shaped `0×8×1×56`, which led to repeated loops rather than stopping tokens. That export was verified wrong on the machine by `MergedProbe`, which encodes the same test sentence through both the merged and Hachimi graphs and reports mismatched output despite identical tokenizer logic.
2. The recomputation branch — feeding `[decoderStartId] + beam.tokens` at every step — matched the author’s reference sentences.
3. These models are small enough that the encoder cost dominates; recomputing the decoder from the start adds negligible overhead next to a second encoder pass and pays out clearly in deterministic output.

The shape of each empty cache cell is computed per input rather than assumed:

- Layer is indexed by `0..layers−1`.
- Each layer declares `key` then `value` for both `decoder` and `encoder`.
- `encoder.*` shapes use `sourceIds.size`; decoder shapes use length `0`.
- Cell dtype is read from `pastInputNames(i).info.type` — half precision when the export is FP16/BF16, float otherwise — so `ShortBuffer` is used only when the graph explicitly declares it.

#### Autoregressive decoding loop

Inside `run`, the encoder produces `last_hidden_state` once. For each decoding step up to `maxNewTokens` (default 128) and while fewer than `beamWidth` hypotheses have finished:

- `logitsFor(prefix)` builds the current-step prefix tensor and the necessary masks, calls `decoder.run(inputs)`, and slices the final-row logits. Rows are selected by dividing the output buffer length by `logitsWidth`; half and BF16 buffers are converted through `halfToFloat` / `bfloatToFloat`, whose comments preserve subnormals and inf/NaN semantics.
- `prefix` is always `[decoderStartId] ++ beam.tokens` mapped through `keepIds` only on generation IDs — real vocabulary ids are fed to the embeddings, never trimmed-column indices, because the model embeddings span the full vocabulary.
- `MoxhiBeamSearch.expand(live, logitsPerBeam, beamWidth, outputEosId)` returns new live beams and those ending in EOS; width 1 short-circuits after the first finish.
- On completion, `best(finished.ifEmpty { live })` selects the winner by `normalizedScore()`.
- Tensors are closed through nested `try/finally` blocks in dependency order: decoder mask, step tensor, encoder result, source tensor, attention tensor, past tensors.

```mermaid
flowchart TD
    Entry(["run(sourceIds)"]) --> CancelCheck{"isCancelled()?"}
    CancelCheck -->|Yes| Throw["Throw CancellationException"]
    CancelCheck -->|No| BuildSrc["Build input_ids + attention_mask"]
    BuildSrc --> CacheFlag{"cacheBranch?"}
    CacheFlag -->|Yes| AllocPast["Allocate past_key_values<br/>dtype from graph info"]
    CacheFlag -->|No| SkipPast["No cache tensors"]
    AllocPast --> EncRun["encoder.run → last_hidden_state"]
    SkipPast --> EncRun
    EncRun --> StepLoop{"steps < maxNewTokens<br/>and finished < beamWidth"}
    StepLoop -->|No| Select["MoxhiBeamSearch.best"]
    StepLoop -->|Yes| BuildPrefix["[decoderStartId] + beam.tokens"]
    BuildPrefix --> LogitsFor["logitsFor(prefix)<br/>full-prefix decoder run"]
    LogitsFor --> Expand["MoxhiBeamSearch.expand<br/>keepIds remap for output ids"]
    Expand --> StepCount{"beamWidth == 1<br/>and finished > 0?"}
    StepCount -->|Yes| Select
    StepCount -->|No| StepLoop
    Select --> Close["Close tensors in reverse order"]
    Close --> Return["Return best token list"]
```

**Diagram sources**
- [MoxhiOnnxTranslator.kt:141-300](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L141-L300)
- [MoxhiBeamSearch.kt:38-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L38-L81)

#### Joint-source handling and retry-after-context-mismatch

`jointSource` is the conditional branch controlled by `MoxhiPreferences.contextWindow`:

1. Returns `null` immediately when `context` is null or blank.
2. Computes remaining budget as `maxPositionEmbeddings - passage.size - RESERVE`.
3. Iterates `MoxhiContext.sentences(context).asReversed()` — newest sentence first — encoding each without appending EOS. If the sentence itself exceeds the budget, stop; do not include a partial training sentence.
4. If nothing fit, return `null`; the caller falls back to standalone translation.
5. Concatenate kept sentences followed by the passage, and record `kept.size + 1` as the expected part count.

Because `MoxhiContext.sentences` reverses the incoming list, adding to `kept.addFirst` preserves chronological order in the resulting ID list. The budget cut happens at the **front** of the context window, not the back, precisely so the current sentence’s tail survives — cutting from the end would drop the answer-bearing part of the target sentence. The reservation buffer prevents attention bleed onto the trailing answer space at the exact cap.

Back in `translate`, the decoded joint answer is handed to `MoxhiContext.tail(decoded, joint.parts)`. If that returns a value — meaning the reply split into exactly the expected number of parts, the tail contains letters or digits, and it ends on a proper terminator — the caller logs `ctx = joint.parts` and `joint = true` and returns it. Otherwise it re-runs `run(passage)` alone, logging `ctx = 0` and `joint` based on whether context was offered at all. Rejecting the tail deliberately prefers “translated without context” over showing another sentence’s garbled trailing fragment.

Enabling context changes more than just the run:

- `usesContext(s)` delegates to `preferences.contextWindow.value`, so no upstream change is required — the existing `TranslationService` plumbing already maps `usesContext` into the request and feeds the pre-gathered window into the `context` parameter.
- The translation cache identity gains a `-ctx1` suffix, so old entries built without context are not served after the toggle.
- `ReaderScreen` re-translates the page on toggling, so no user ever observes mixed context/no-context output on the same page.

**Section sources**
- [MoxhiOnnxTranslator.kt:80-140](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L80-L140)
- [MoxhiContext.kt:20-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L20-L90)
- [MoxhiTranslationService.kt:120-200](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L120-L200)
- [moxhimt.md:130-220](file://docs/fork/moxhimt.md#L130-L220)

### Graph-family verification

`Moxhi60Check.main` iterates over the exported `tokenizer.json` and ONNX files, printing tokenizer type/vocab/merge counts/b-fallback flags plus every input/output name and shape. Because it opens each graph through `OrtEnvironment.createSession`, it validates that the binary loads successfully and that its declared signatures match what the Kotlin side expects — a practical check performed on the desktop before committing a new export to the pinned revision.

`MergedProbe` goes further: it rebuilds the tokenizer from `60_tokenizer.json`, encodes one Chinese sentence, then runs the merged encoder and a self-contained greedy-for-now beam through the merged decoder. It allocates 8 empty past tensors matching the decoder’s declared shapes, feeds `use_cache_branch = false`, and decodes through 64 steps taking the top-4 candidates per beam. The comment states the decision criterion plainly — if MOXHI comes out correct and HACHIMI comes out wrong with the same tokenizer, the tokenizer is sound and the QT weights expect different inputs. Both scripts depend only on ONNX Runtime and JSON parsing jars; the `MergedProbe` route is essentially the same algorithm as the Kotlin class, which makes mismatches attributable to the model rather than the tokenizer.

**Section sources**
- [Moxhi60Check.java:1-62](file://hack/reproducer/moxhi60check/Moxhi60Check.java#L1-L62)
- [MergedProbe.java:1-222](file://hack/reproducer/moxhi60check/MergedProbe.java#L1-L222)

### Thread discipline and lifecycle

`MoxhiOnnxTranslator` exposes one synchronized block around `translate`. Inside, the outer `run` allocates `sourceTensor`, `attentionTensor`, and `pastTensors`, then enters a nested try that owns `encoderResult` and the per-step decoder mask/tensor. Closing paths follow the reverse allocation order. `close()` re-acquires `lock` so an in-flight native `decoder.run` never races a `close()` that pulls `OrtSession` handles away from under it.

`MoxhiTranslationService` holds a single `heldTranslator` for the currently selected set and constructs a fresh temporary translator only when translating on a different set (benchmark, preview). `MoxhiBeamSearch` itself holds no resources and is safe to share across calls. The `MoxhiTranslationService` coroutine context is background-oriented — IO-dispatched operations are wrapped in `withContext(Dispatchers.IO)` for disk and update checking, while the actual per-sentence call is serialized by the translator lock rather than by running parallel coroutines.

**Section sources**
- [MoxhiOnnxTranslator.kt:270-360](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L270-L360)
- [MoxhiTranslationService.kt:225-315](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L225-L315)
- [MoxhiBeamSearch.kt:1-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L1-L81)

## Dependency Analysis

```mermaid
classDiagram
    class MoxhiOnnxTranslator {
        -env OrtEnvironment
        -options SessionOptions
        -encoder OrtSession
        -decoder OrtSession
        -tokenizer MoxhiTokenizer
        -config MoxhiConfig
        -maxNewTokens int
        -beamWidth int
        -setLabel String
        -keepIds IntArray?
        -lock Any
        +translate(text, context, isCancelled) String
        -jointSource(context, passage) Joint?
        -run(sourceIds, isCancelled) List~Int~
        +open(...) MoxhiOnnxTranslator
        +keepIdsFrom(json) IntArray
        +pastInputNames(layers) List~String~
        +boundToPositions(ids, max, eos) List~Int~
    }

    class MoxhiBeamSearch {
        <<object>>
        +logSoftmax(logits) FloatArray
        +topK(values, count) List~Int~
        +expand(live, logits, beamWidth, eosId) Pair
        +best(hypotheses) MoxhiBeam?
    }

    class MoxhiBeam {
        +tokens List~Int~
        +score float
        +normalizedScore() float
    }

    class MoxhiConfig {
        +padId int
        +bosId int
        +eosId int
        +decoderStartId int
        +decoderLayers int
        +decoderHeads int
        +dModel int
        +maxPositionEmbeddings int
        +vocabSize int
        +headDim int
        +fromJson(json) MoxhiConfig
    }

    class MoxhiTokenizer {
        +encode(text, addEos) List~Int~
        +decode(ids) String
        +fromTokenizerJson(json) MoxhiTokenizer
    }

    class MoxhiContext {
        <<object>>
        +RESERVE int
        +sentences(text) List~String~
        +tail(reply, parts) String?
    }

    class MoxhiPreferences {
        +bilingual StateFlow
        +contextWindow StateFlow
        +modelChoice StateFlow
        +terms StateFlow
        +setContextWindow(value) void
    }

    class MoxhiTranslationService {
        +usesContext(s) boolean
        +translate(passage, context) Result
        +translateWith(set, ...)
    }

    MoxhiOnnxTranslator --> MoxhiBeamSearch : "uses expand/best"
    MoxhiOnnxTranslator --> MoxhiBeam : "creates"
    MoxhiOnnxTranslator --> MoxhiTokenizer : "encodes and decodes"
    MoxhiOnnxTranslator --> MoxhiConfig : "reads shapes and limits"
    MoxhiOnnxTranslator --> MoxhiContext : "joint split and tail check"
    MoxhiOnnxTranslator --> MoxhiPreferences : "not directly; via service"
    MoxhiTranslationService --> MoxhiOnnxTranslator : "owns and calls"
    MoxhiTranslationService --> MoxhiPreferences : "reads"
```

**Diagram sources**
- [MoxhiOnnxTranslator.kt:30-360](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L30-L360)
- [MoxhiBeamSearch.kt:1-81](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L1-L81)
- [MoxhiConfig.kt:1-39](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiConfig.kt#L1-L39)
- [MoxhiTokenizer.kt:1-165](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L1-L165)
- [MoxhiContext.kt:1-90](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L1-L90)
- [MoxhiPreferences.kt:1-151](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiPreferences.kt#L1-L151)
- [MoxhiTranslationService.kt:174-315](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTranslationService.kt#L174-L315)

Coupling observations:

- The tokenizer depends on `org.json.JSONObject` for parsing `tokenizer.json` but is otherwise pure Kotlin.
- `MoxhiBeamSearch` has zero external dependencies and can be unit-tested independently.
- `MoxhiOnnxTranslator` depends on `android.os.Debug` only for the `rssKb` field of `moxhi-run`; removing the debug build branch eliminates that Android dependency for library consumers.
- The only mutation point in context splitting is the local `buildSentence` buffer within `MoxhiContext.sentences` and `tail`; callers receive immutable lists.
- `MoxhiPreferences` uses thread-safe `@Synchronized` term operations but mutates the underlying `SharedPreferences` asynchronously through `apply()`, so observers may race with persistence — acceptable for transient settings since the flows themselves are process-local singletons.

## Performance Considerations

All device numbers come from `docs/fork/moxhimt.md`, measured on Samsung SM-G991B (Exynos 2100, Android 15, dev 0.37.0-dev), median time per sentence for a fixed test list:

| Model family | Alone (run 1 / run 2) | With context (run 1 / run 2) | Sentences rejected by tail-split |
|---|---|---|---|
| MoxhiMT-60 | 1.97 / 2.00 s | 4.70 / 4.75 s | 7/16 |
| MoxhiMT-30 FP32 | 4.38 / 4.25 s | 7.09 / 7.18 s | 11/16 |
| HachimiMT-30 | 3.20 / 3.23 s | 5.00 / 5.01 s | 9/16 |
| HachimiMT-60-QT | 2.81 / 2.91 s | 4.49 / 4.56 s | 12/16 |

Interpretation points grounded in the implementation:

- **Beam width vs latency:** increasing `beamWidth` above 4 increases per-step computation because `topK` scans the full candidate set for each live beam. The width choice affects only the decoder step, never the encoder. Greedy (`beamWidth == 1`) avoids the reported repeated-tail problem entirely for the QT family and is the conservative baseline for unstable exports.
- **Context-window cost:** every toggle enables a second run whenever `MoxhiContext.tail` rejects the joint reply. The rejection rate in the table reflects how often the model merges two answers or stops mid-quote, and each rejection adds a standalone decode. That is why the default stays off and the benchmark documents both runs separated by 13 minutes — variance within ~3%, enough that rounded per-model figures are meaningful.
- **Encoder amortization:** because `last_hidden_state` is reused across all decoder steps, there is exactly one encoder cost per sentence, regardless of length. Longer sentences increase decoder workload linearly in token count, not quadratically.
- **Head-dimension and precision:** `headDim = dModel / decoderHeads = 448 / 8 = 56` explains the suspicious `56` in the historical corrupted KV shape `0×8×1×56`. Reading dtype from the input graph info rather than assuming float avoids the `0×8×1×56` allocation mismatch at construction time.
- **Trimmed-logit slicing:** the split decoder emits exactly 5,951 columns; every comparison in `logitsFor` and `MoxhiBeamSearch.topK` must index through `keepIds`. Using `vocabSize` against a split graph would mis-index logits and produce incorrect scores.
- **RAM discipline:** sequential serialization under `lock` plus the per-sentence scope of `MoxhiTranslationService.translateWith` ensures that a page-turning scan never holds multiple `OrtSession` objects in flight; `close()` disposes both sessions atomically relative to the lock, preventing native memory leaks between pages.

[No sources needed since this section provides general guidance]

## Troubleshooting Guide

**Symptom: translation repeats the same phrase indefinitely.**
Cause: the decoding loop continued past the first finished hypothesis when using a wider-than-1 beam on these exports. Fix: set `beamWidth = 1` for the affected model set. `MoxhiBeamSearch.best` will still select the earliest finished hypothesis when `finished` is non-empty.

**Symptom: decoded output is wrong on the machine but correct through the merged graph.**
Cause: the QT family requires the split topology and full-prefix input format; feeding it through `use_cache_branch = false` with empty past tensors does not reproduce the split graph’s embedded encoding. Verify with `MergedProbe` using the same tokenizer for both families.

**Symptom: tail-split rejects the answer almost everywhere.**
Inspect the rejected pattern through `moxhi-run` logs. Rejection occurs when `MoxhiContext.sentices` returns a part count that does not match `joint.parts`, when the tail has no alphanumeric characters, or when the tail does not terminate on `。！？.!?…` past any closing symbol. A high rejection ratio means the model tends to merge two responses; the fallback translates the single sentence alone.

**Symptom: `trim_meta keep_ids do not contain the eos token`.**
`MoxhiOnnxTranslator` asserts that `config.eosId` exists inside `keepIds` during construction. An out-of-sync `config.json` and `trim_meta.json` from different model revisions will fail here. Ensure both belong to the same pinned `MoxhiModelSet.revision`.

**Symptom: crash or shape error when allocating past tensors.**
If a newer export declares a different head dimension or cache dtype than `config.decoderHeads` and `config.headDim`, the manually allocated cell size will disagree. Run `Moxhi60Check` against the freshly downloaded files to print the real input shapes, then verify them against `pastInputNames(config.decoderLayers)`.

**Symptom: context toggle appears ignored.**
Confirm `usesContext` returns true through the settings view and that `-ctx1` is being appended to the model identity. Caching keys distinguish context-enabled and context-disabled results, so clearing the toggle without a page re-translate would otherwise show an older result. Also confirm the context window actually fits the position budget — a single very long prior sentence can push everything past the cap and force a silent fallback to standalone decoding.

**Symptom: timeout or unresponsive translation.**
`isCancelled()` is polled at the entry of `translate` and inside `run`'s loop body. A canceller that does not drive `isCancelled` cannot interrupt an ongoing `decoder.run`; ensure the upstream coroutine cancels the request scope holding the page translation.

**Logcat inspection:** every sentence emits exactly one line under `moxhi-run`. Parsing `ms=` gives per-sentence latency, `src=` shows the capped input length, `ctx=` distinguishes contextual from standalone runs, `joint=` shows context was attempted, and `rssKb=` exposes heap pressure when building the debug variant.

**Section sources**
- [MoxhiOnnxTranslator.kt:100-135](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L100-L135)
- [MoxhiOnnxTranslator.kt:141-310](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L141-L310)
- [MoxhiContext.kt:50-85](file://app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiContext.kt#L50-L85)
- [Moxhi60Check.java:30-62](file://hack/reproducer/moxhi60check/Moxhi60Check.java#L30-L62)

## Conclusion

`MoxhiOnnxTranslator` is deliberately minimal at its interface: `translate(text, context, isCancelled)` takes a single sentence and an optional preceding window, serializes execution, and returns exactly one sentence. All complexity lives in three supporting pieces.

`MoxhiBeamSearch` contributes only log-softmax, top-K selection, expansion, and normalized-score selection — no graph, no allocator. `MoxhiConfig` contributes only the numeric schema fields required to allocate attention and cache shapes correctly. `MoxhiTokenizer` and `MoxhiContext` handle the input and output boundaries.

The two graph topologies are distinguished purely from the decoder's runtime signatures, with the merged family accepting a cache flag plus empty past tensors and the split family emitting a fixed column set mapped through `keep_ids`. The KV-cache branch is retained only as a graph-shape consumer; it is skipped because the FP32 export produced a corrupted `0×8×1×56` encoder-KV shape and repeated output, while full-prefix recomputation reproduces the author's reference sentences deterministically.

Per-sentence execution is a constrained but justified choice: it matches the training corpus, respects the 512-position attention limit, isolates failures into the upstream sentence cache, and avoids losing the tail segment of a long passage. Joint source handling reserves 8 positions, cuts context from the front, and retries alone whenever the reply does not split back into the promised part count with a valid sentence-ending tail. Performance is observable through `moxhi-run`, and the device benchmark confirms context nearly doubles latency while leaving quality improvements confined to cases where pronoun dropping materially changes the result.

Cross-references: the glossary polish layer sits atop this pipeline in `MoxhiPolish`/`MoxhiGlossary`, and the setting surfaces live under `MoxhiSettingsRows` behind `MoxhiPreferences.contextWindow`.

[No sources needed since this section summarizes without analyzing specific files]