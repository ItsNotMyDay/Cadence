# Cade Local Function Router — implementation contract

Status: foundation only. The FunctionGemma model runtime and fine-tuning dataset are intentionally deferred.

## Goal

Run a small on-device function-calling model before the existing Gateway request path:

1. The local router receives the original user message and the skill catalogue.
2. It receives only relevant Android function definitions plus the synthetic `handoff_to_gateway` function.
3. It returns one of:
   - one or more local Android tool calls;
   - a handoff to the configured Cade Gateway;
   - a clarification request;
   - no tool call (ordinary chat / fallback).
4. Android actions are executed only by Kotlin through `LocalActionExecutor` and `AndroidToolRegistry`.
5. Complex requests continue through the existing Gateway endpoint, API key, model selection, streaming and conversation-memory path.

The router must never access Android APIs directly and must never be treated as a security boundary. Kotlin validates every tool name and argument and Android permissions remain authoritative.

## Skills

| Skill ID | Scope |
|---|---|
| `organizer` | Notes, tasks, reminders, calendar, alarms and timers |
| `communication` | Contacts, calls and share text |
| `device_control` | Torch, volume, brightness, Wi-Fi panel, Bluetooth request and settings |
| `navigation` | Location, map search and web search |
| `device_status` | Battery, network, Bluetooth, audio, brightness, hardware and storage state |
| `media` | Installed apps, app launch and camera launch |

Use `LocalSkillCatalog.definitionsForSkills(ids)` to obtain OpenAI-compatible function schemas. This method appends the synthetic `handoff_to_gateway` tool. Skill metadata is available through `skillIndexJson()`.

## Handoff protocol

The local model calls `handoff_to_gateway(reason, requires_device_context)`. The original user text and full conversation history are retained by the caller; the model must not rewrite or replace the original request.

`LocalRouterContract.createGatewayHandoff(...)` defines a versioned envelope:
- protocol: `cade-local-router`
- version: `1`
- route: `gateway`
- user_message: original user text
- reason: local routing reason
- history: prior conversation history
- device_context: explicitly selected, minimum necessary results from local tools

The envelope is an internal routing contract, not a new public Gateway endpoint. The implementation should feed the original user message and selected context into the existing chat-completions request, not POST this envelope to an unsupported endpoint.

A handoff must be mutually exclusive with local tool calls in a single routing decision. If the user request needs device data before complex reasoning, the local model may first call read-only local tools, then hand off with those results included.

## New Android functions in this phase

- Flashlight: `torch_on`, `torch_off`, `torch_status`
- Volume: `get_volume`, `set_volume`, `adjust_volume`
- Brightness: `get_brightness`, `set_brightness`
- Location: `get_location` (returns last-known position and its age; it does not claim that a cached location is live)
- Wi-Fi: `get_wifi_status`, `open_wifi_panel`
- Bluetooth: `get_bluetooth_status`, `request_bluetooth_enable`
- Device: `get_device_info`, `get_storage_status`, `get_power_state`
- Maps: `open_map`

Android restrictions are respected:
- Wi-Fi is not silently toggled; Android 10+ blocks third-party `setWifiEnabled`, so Cade opens the system Wi-Fi panel.
- Bluetooth enablement is requested through Android's confirmation activity.
- Global brightness writes require special `WRITE_SETTINGS` access.
- Location requires user-granted location permission. The initial function reports last-known location with age and accuracy, not a guaranteed fresh fix.
- Flashlight may become unavailable while the camera or another app owns camera resources.
- Notification, alarm, calendar, contacts and call confirmations stay in native Kotlin.

## Shared execution

The current Gateway tool-calling loop and future local FunctionGemma loop must execute calls through `LocalActionExecutor`. This preserves the same confirmation prompts and native operation implementation regardless of which model chose the function.

## Deferred

- FunctionGemma model packaging/runtime (LiteRT or MediaPipe adapter).
- Dataset generation, Russian utterance coverage and SFT/LoRA.
- Skill prediction model and confidence thresholds.
- Offline model installation and model lifecycle.
- End-to-end local-first integration into `CadeResponseService`.

## Acceptance checks for this foundation

- Android module compiles.
- Existing 33 tools remain present.
- New functions are discoverable by skill and in the full Android registry.
- Unknown tool names and mixed handoff/local calls are rejected.
- The old Gateway function-calling path still uses the shared native executor.
