# Cade Local Function Router

Status: the native router contract, LiteRT-LM runtime adapter and local-first request path are implemented. The model file and fine-tuning dataset are not bundled.

## Architecture

1. Cade receives the user message.
2. A lightweight keyword filter selects candidate skills and one or two concrete tools.
3. The Google Mobile Actions adapter limits this checkpoint to the five Cade actions mapped to its training functions: flashlight on/off, Wi-Fi settings, map search and calendar event creation. Cade-only tools are handed directly to Gateway until a Cade-specific fine-tune exists.
4. Russian flashlight and Wi-Fi commands are normalized to the short English phrases used by the Mobile Actions task. Map commands are normalized to an English instruction; MapQueryParser extracts the destination from Russian and English navigation phrasing while preserving the original place spelling. Calendar creation is selected only when the user explicitly asks to add/schedule an event and CalendarCommandParser can extract a title and exact date; it resolves supported relative dates against the device's local date and uses only unambiguous times.
5. LiteRT-LM receives compact schemas matching the Mobile Actions function names, descriptions, property order and parameter shapes.
6. The system instruction is the exact FunctionGemma developer prompt. LiteRT-LM's FunctionGemma template renders it as a developer turn and appends the function declarations to that same turn.
7. The app does not enable LiteRT-LM constrained decoding or pass `ToolChoice.Required`: the packaged Android runtime reports that LLGuidance/FST constraints are unavailable. FunctionGemma therefore makes normal unconstrained function predictions from the registered declarations.
8. If FunctionGemma returns no call or inference fails for a single unambiguous flashlight, Wi-Fi-settings, map, or fully parsed calendar-creation command, Cade uses a narrow deterministic local fallback. Explicit map requests are also stabilized after inference: a Gateway handoff or an incorrect model-generated query is replaced with the destination parsed from the original user message. A bare “open map” command launches the map app without inventing a destination. These calls still pass through LocalActionExecutor and its native permission/confirmation checks. For calendar creation, the original user's exact title/date/time takes precedence over unconstrained model output.
9. The local model returns structured function calls. Automatic tool execution in LiteRT-LM is disabled.
10. Cade maps Google's function names back to native tool names, validates every call, then executes through LocalActionExecutor / AndroidToolRegistry. Existing Android permissions and confirmations remain in force.
11. Unsupported actions and general questions continue to the existing Gateway chat-completions path.

The router sees the latest user message only at this stage. Conversation-aware references, multi-step device-context collection and confidence calibration are future improvements.

## Local skills

| Skill ID | Scope |
|---|---|
| organizer | Notes, tasks, reminders, calendar, alarms and timers |
| communication | Contacts, calls and share text |
| device_control | Torch, volume, brightness, Wi-Fi panel, Bluetooth request and settings |
| navigation | Last-known location, map search and web search |
| device_status | Battery, network, Bluetooth, audio, brightness, hardware and storage state |
| media | Installed apps, app launch and camera launch |

Use LocalSkillCatalog.definitionsForSkills(ids) to get OpenAI-compatible function schemas. The synthetic handoff_to_gateway function is added separately.

## Handoff

The local model calls handoff_to_gateway(reason, requires_device_context) for general questions, explanations, planning, research, unsupported functions or requests that need Strata.

The current implementation preserves the original conversation and continues through the existing Gateway endpoint, token, model and streaming path. The model-generated handoff reason is not promoted into a system instruction. It does not send an unsupported new API envelope to Gateway.

Mixed handoff and Android calls are rejected. The current first iteration does not yet support a multi-step plan such as “read calendar, then hand the results to Gateway”; it either executes the returned local call set or hands the message to Gateway.

## Model lifecycle

- Runtime: Google LiteRT-LM Android, pinned to 0.20.1.
- Engine backend: CPU with 2–4 threads for broad device compatibility.
- Engine initialization is lazy and occurs off the UI thread, on the first eligible local request.
- Engine stays loaded while local routing is enabled; it is released when routing is disabled, the model is replaced, the model is removed, or Cade's full data wipe runs.
- Maximum route generation: 128 tokens.
- Mobile Actions sampling follows the Google AI Edge Gallery defaults: topK 64, topP 0.95 and temperature 0.
- The Mobile Actions Q8 artifact has a 1024-token context; do not send complete skill schemas or verbose system instructions.
- FunctionGemma is used only when Cade's deterministic filter finds one supported action. Because the packaged runtime has no constrained decoding, the router also retains narrow deterministic fallbacks for explicit flashlight, Wi-Fi, map and fully parsed calendar commands.
- Native Android actions remain the single source of truth for permissions and execution.

## Model file format

Cade imports or downloads a ready-to-run .litertlm file into private app storage: files/local-models/functiongemma.litertlm.

The model manager accepts:
- an Android document picker import;
- a direct HTTPS URL ending in .litertlm;
- an optional Bearer token for gated model hosts such as Hugging Face.

The installer streams to a temporary file, checks size and available storage, then commits the completed file. The current guard is 1 MB minimum and 2 GB maximum.

A Hugging Face .safetensors checkpoint cannot be loaded directly by LiteRT-LM. The base google/functiongemma-270m-it checkpoint is distributed in the Hugging Face weights format; it must first be converted/exported to the LiteRT-LM .litertlm format using the official Google AI Edge conversion workflow. Do not rename a .safetensors file to .litertlm.

Google also publishes a gated, task-fine-tuned Mobile Actions checkpoint in `litert-community/functiongemma-270m-ft-mobile-actions`: `mobile_actions_q8_ekv1024.litertlm` (about 289 MB). Cade's Settings screen can prefill its direct HTTPS URL. Accept the Gemma terms on Hugging Face and use a read token to download it. This verifies the LiteRT-LM runtime and local tool-call path, but it is not trained on Cade's tool schemas and is not a quality benchmark for the final router.

## Current limitations

- No model checkpoint is bundled or downloaded automatically.
- The router currently processes the latest user message, not the full conversation context.
- Candidate-skill and concrete-tool filtering are deterministic prefilters. FunctionGemma receives only the selected Mobile Actions tools; MapQueryParser and CalendarCommandParser replace model-guessed destinations or date/time values when the original request is unambiguous.
- The installed Mobile Actions fine-tune is only used for flashlight on/off, Wi-Fi settings, map search and calendar event creation. Google Mobile Actions also includes contact creation and email sending, but Cade does not expose those functions. Other Cade tools are handed to Gateway rather than sent to a model that was not trained for them.
- Russian normalization is deterministic for flashlight and Wi-Fi. MapQueryParser handles common map and navigation phrasing. CalendarCommandParser handles explicit event creation with numeric/ISO dates, Russian month names, today/tomorrow/day-after-tomorrow, relative day counts, weekdays, and explicit clock times. Calendar queries and ambiguous date/time requests are handed to Gateway rather than being misrouted into event creation. Parser cases are covered by JVM unit tests; the system calendar write permission flow still needs on-device validation.
- CPU backend is the initial compatibility path. GPU/NPU delegate selection and device-specific benchmarking remain future work.
- No dataset generation, SFT or LoRA is included in this stage.
- A local runtime error falls back to Gateway rather than blocking normal chat.

## Android safety

- The model never calls Android APIs directly.
- Unknown function names and mixed routing decisions are rejected.
- Local execution goes through LocalActionExecutor.
- System confirmations and Android runtime/special permissions remain mandatory.
- Wi-Fi is not silently toggled; Android's system panel is used.
- Bluetooth enablement uses the system confirmation activity.
- Global brightness writes require special WRITE_SETTINGS access.
- Location requires user-granted location permission and currently returns a cached last-known fix with age and accuracy, not a guaranteed live fix.
