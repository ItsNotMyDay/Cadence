# FunctionGemma Runtime Setup

This note describes the current on-device runtime integration. The dataset and fine-tuning workflow are deliberately deferred.

## Requirements

- Android app build: JDK 17, Android SDK 36.
- LiteRT-LM Android dependency: com.google.ai.edge.litertlm:litertlm-android:0.20.1.
- Kotlin Gradle plugin: 2.5.0 (needed for the current LiteRT-LM Kotlin metadata).
- A model exported in LiteRT-LM .litertlm format.

## Install a model

Open Cade → Settings → Local FunctionGemma.

You can either:
1. Press Import model and select a local .litertlm document.
2. Enter a direct HTTPS URL ending in .litertlm. For a gated Hugging Face repo, enter an access token in the optional token field and press Download.

The file is installed into Cade's private app storage. It is not stored in Downloads or shared with other apps. Removing the model deletes the private model file.

The base FunctionGemma HF repository currently exposes the model checkpoint as .safetensors. That is not directly loadable by LiteRT-LM. It must be converted first using the Google AI Edge / LiteRT export workflow. The app deliberately refuses a .safetensors upload/download instead of accepting a file that cannot run.

The `litert-community/functiongemma-270m-ft-mobile-actions` Hugging Face repository provides a ready-to-run CPU checkpoint named `mobile_actions_q8_ekv1024.litertlm` (about 289 MB). Its embedding KV cache is 1024 tokens, and the published fine-tuning examples use a maximum sequence length of 997 tokens. This is a strict prompt budget, not a 1024-token output allowance. The Settings screen has a button that fills in its direct HTTPS download URL.

This repository is gated by the Gemma license: first open [the model page](https://huggingface.co/litert-community/functiongemma-270m-ft-mobile-actions), accept the terms, then create a Hugging Face read token and paste it into Cade's token field.

This is a task-fine-tuned Google Mobile Actions checkpoint, not a Cade-specific model. Its published fine-tune supports seven functions: flashlight on/off, create contact, send email, show map, open Wi-Fi settings and create calendar event. Cade maps the compatible flashlight, map, Wi-Fi and calendar function names to native actions. Other Cade tools are exposed with compact schemas as an experimental fallback; quality is not guaranteed until a Cade-specific fine-tune is trained. Do not use its results as a quality benchmark for the final router.

## Enable local routing

After a valid model file is installed, switch on Local routing in the same settings section.

A local router request:
- runs FunctionGemma on the phone using LiteRT-LM's CPU backend;
- exposes only one or two narrowly selected functions, with compact JSON schemas and a short system instruction, to remain inside the 1024-token context window;
- returns function calls without auto-executing them inside LiteRT-LM;
- executes actions with Cade's native Kotlin executor and permission/confirmation checks.

General/complex questions and unsupported requests are handed to the configured Gateway. If the local model cannot initialize or returns no function call, Cade also falls back to Gateway.

The engine loads on the first local request, remains resident while enabled and is released when local routing is disabled, the model is removed/replaced, or all Cade data is wiped.

## Test matrix

After importing a compatible .litertlm:
- “Включи фонарик” → torch_on, local, no Gateway request.
- “Сделай громкость музыки 30 процентов” → set_volume, local.
- “Сколько осталось заряда?” → get_device_status, local.
- “Открой карту с Амстердамом” → open_map, local.
- “Объясни, почему телефон быстро разряжается” → handoff_to_gateway.
- A request outside the known skills → Gateway fallback.

The first version only passes the latest user message to FunctionGemma. Pronoun resolution, conversation context and multi-step device-data collection are future improvements.

## Full wipe

Cade's Полностью очистить все данные Cade removes the installed local model, its preferences and its inference cache as part of the app-private data cleanup.
