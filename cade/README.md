# Cade — Android AI Assistant

Standalone native Android assistant for Cade. It routes supported device actions locally and sends other requests through Cade Gateway to an LLM running on the user's computer. The phone can reach Gateway over any configured network path, including a mesh VPN or a local network.

## Current features
- Native Compose chat, model discovery and streaming chat completions.
- Optional offline chat with an imported `.litertlm` model; local-only mode does not contact Cade Gateway.
- Russian speech-to-text input inside the app using Android's speech recognition provider.
- Text-to-speech playback for assistant responses.
- Optional foreground wake phrase listener for «Привет, Кэйд» while the app is minimized or the screen is locked.
- Wake phrase detection opens a notification; any words spoken after the wake phrase are passed into the chat input when Android opens the app.

## Native Android tools

The native action registry currently exposes 50 tools. The catalogue groups them into six local skills for the planned on-device FunctionGemma router:
- `organizer`: notes, tasks, reminders, calendar, alarms and timers.
- `communication`: contacts, calls and text sharing.
- `device_control`: flashlight, volume, brightness, Wi-Fi panel, Bluetooth request and system settings.
- `navigation`: last-known location, map search and web search.
- `device_status`: battery, network, Bluetooth, volume, brightness, hardware and storage status.
- `media`: app discovery/launch and camera launch.

Additional device tools include `torch_on/off/status`, `get_volume`, `set_volume`, `adjust_volume`, `get_brightness`, `set_brightness`, `get_location`, `get_wifi_status`, `open_wifi_panel`, `get_bluetooth_status`, `request_bluetooth_enable`, `get_device_info`, `get_storage_status`, `get_power_state` and `open_map`.

Android remains in control of restricted operations: Wi-Fi is not silently toggled, Bluetooth enablement uses the system confirmation flow, system brightness writes require the special write-settings access, and location requires user-granted location permission. The initial location tool reports the cached last-known fix together with its age and accuracy.

The local-router contract is documented in [FUNCTIONGEMMA_ROUTER.md](../docs/FUNCTIONGEMMA_ROUTER.md), and installation/runtime details are in [FUNCTIONGEMMA_RUNTIME.md](../docs/FUNCTIONGEMMA_RUNTIME.md). Cade includes a LiteRT-LM runtime adapter and a private model manager. Import a ready-to-run `.litertlm` file; raw Hugging Face `.safetensors` weights are not accepted. Imports are limited by available device storage rather than a fixed 2 GiB ceiling. Cade currently initializes the Android LiteRT-LM runtime with the CPU backend. For Gemma 4 E2B or E4B, import the standard Android model file: `gemma-4-E2B-it.litertlm` or `gemma-4-E4B-it.litertlm`. Do not import browser-only `-web.litertlm` files (built for LiteRT-LM.js/WebGPU), GPU-specific `-gpu.litertlm` files, or hardware-specific NPU files. The [Gemma 4 E4B Android CPU artifact](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/blob/main/gemma-4-E4B-it.litertlm) is available in the LiteRT Community repository. The optional «Использовать только локальную модель» setting sends the current text conversation directly to the on-device model and never falls back to Gateway. Cade selects request-specific native tool schemas when the intent is recognized; otherwise it exposes the tools in the relevant skill. Tool calls are manually executed by Cade through LocalActionExecutor; Android permissions and confirmation prompts remain in force, and tool results are sent back to the model for its final response. This mode supports text input; image input remains unavailable. A model must support LiteRT-LM function calling for tool use; otherwise it can still answer ordinary text questions locally. The separate FunctionGemma mobile-action router currently supports the five actions represented in its Mobile Actions adapter (flashlight on/off, Wi-Fi settings, map display and calendar event creation); timer creation is handled by a deterministic native route. Other custom tools in this quick-router mode are handed to Gateway rather than being presented as FunctionGemma functions.

Cade exposes native tools to models that support OpenAI-compatible function/tool calling:

- `save_note` / `list_notes` / `update_note` / `delete_note` / `search_notes`: full local note CRUD and search in Cade's private app storage.
- `set_alarm` / `set_timer`: send Android Clock intents (`ACTION_SET_ALARM` / `ACTION_SET_TIMER`) with `EXTRA_SKIP_UI` so the system Clock app can create the alarm or timer without intentionally showing its setup screen. The exact behavior depends on the Clock app installed by the device manufacturer.
- `create_task` / `list_tasks` / `complete_task` / `delete_task`: local task CRUD, with optional due date. Task due dates are informational and do not automatically notify yet.
- `schedule_reminder` / `list_reminders` / `cancel_reminder`: schedule, inspect and cancel local Android notifications. The first schedule request asks for Android notification permission. Reminders use inexact `AlarmManager.setAndAllowWhileIdle` alarms to avoid requesting special exact-alarm access; delivery can be delayed by Doze or manufacturer battery restrictions. Pending reminders are restored after device reboot and app replacement.
- `create_calendar_event`: writes an event directly through `CalendarContract` after calendar write permission has been granted. Events without a user-specified time are all-day events.
- `open_calendar` / `list_calendar_events` / `search_calendar_events` / `update_calendar_event` / `delete_calendar_event`: open, read, search, update and remove calendar entries. Read/write operations require the respective Android runtime permissions; recurring events are handled via the system calendar UI to select an occurrence or the whole series.
- `search_contacts`: search contacts by name and return matching phone numbers. Requires the Android runtime contacts permission, requested by Android on first use.
- `call_contact`: place a phone call to a contact by name. Optional `phone_number` selects one of several numbers saved for that contact. Cade must resolve exactly one contact and one phone number, show a separate confirmation with the name and number, then request the Android `CALL_PHONE` runtime permission if needed. If the name or number is ambiguous, no call is made and Cade asks the user to clarify.
- `get_device_status`: report battery level/charging and active network transport without accessing personal data.
- `search_web`: opens Android's web search provider/browser.
- `list_apps` / `open_app`: discover and launch installed apps, subject to Android package-visibility rules.
- `open_settings`: open supported Android settings sections (Wi-Fi, Bluetooth, location, display, sound, date/time, apps, general).
- Chat photo attachments: select an image from the gallery or take a quick camera photo; images are resized and sent as OpenAI-compatible `image_url` content for vision-capable models.
- `open_camera`: opens the camera app; capture and saving remain user-controlled.
- `share_text`: opens Android's share chooser.

The assistant can invoke multiple tools in sequence, then continue its response with the results. Tool execution is capped at five rounds per user message. Cade does not silently send messages or place calls, grant permissions, create calendar entries without confirmation, or bypass Android security. Calendar and contacts are read only after the user grants Android's runtime permission. The contacts permission gives the app access to the device address book while granted; Cade only returns up to ten matches for the requested name. Notes are currently local to this installation and are not synced to Gateway/Strata.

Tool support depends on the selected model and the OpenAI-compatible server accepting the `tools` field and streaming `tool_calls`. Models without function-calling support may return an API error rather than executing tools.

## Android permissions\nThe Settings dialog includes a permission overview for notifications, contacts, calendar and microphone, with separate user-triggered requests and a shortcut to Android app settings. Permissions are never granted automatically. Android may require reopening Settings to refresh the displayed status after returning from the system permission dialog.\n\n## Voice mode notes
Enable one or both wake modes in Settings. Android asks for microphone and notification permissions. Start the listener while Cade is visible; Android restricts starting microphone foreground services from the background. The service displays an ongoing notification while listening.

The wake listener uses the device's configured Android speech recognition provider, not a dedicated low-power on-device hotword engine. Availability, offline recognition, battery use, and lock-screen reliability depend on the device and provider. Some manufacturers may stop background services unless battery optimization is disabled for Cade. A notification tap is required to bring the app to the foreground; Android may prevent apps from opening activities directly from the background.

## Network connection

Gateway starts on `0.0.0.0:8765`, so it listens on all IPv4 network interfaces of the computer. This is the server bind address; it is **not** the address to enter in Cade.

In Settings → Подключение к ЛЛМ, enter the computer's actual IP address reachable from the phone. It may be the computer's VPN address (Tailscale, NetBird or another mesh VPN), its LAN/Wi-Fi address, or another routed address:

```text
http://<computer-ip>:8765/v1
```

Do not enter `0.0.0.0`. The endpoint must expose `GET /models` and `POST /chat/completions`. Use the Gateway Bearer token from the PC's `.env` file.

Restrict inbound port 8765 in the computer's firewall to the phone's VPN/LAN address or a trusted subnet. Gateway forwards requests to the LLM API on the same computer; the phone never connects directly to the LLM runtime. Plain HTTP does not encrypt traffic, so use a trusted network/VPN or configure HTTPS. Do not expose Gateway or Strata ports to the public internet.

For Windows setup and firewall examples, see [Cade Gateway](../cade-gateway/README.md).


## Подтверждение действий

Перед удалением заметки или задачи, изменением заметки, отменой напоминания и передачей текста в другое приложение Cade показывает отдельный диалог с описанием действия. Пока пользователь не нажмёт «Подтвердить», инструмент не выполняется; отказ или закрытие диалога отменяет операцию. Подтверждение нельзя передать через аргументы инструмента или подделать ответом модели. Для будильников и таймеров Cade передаёт команду системному приложению «Часы» с запросом пропустить экран настройки; окончательное поведение зависит от приложения «Часы» производителя устройства.


## Локальная память и режим инкогнито

При первом запуске Cade показывает отдельный запрос согласия на использование памяти. Если пользователь отказывает, приложение продолжает работать в обычном режиме без чтения и записи памяти. Решение можно изменить в настройках.

При включённой памяти текст обычных переписок сохраняется в приватном хранилище приложения на телефоне. Сохраняются последние 60 чатов и до 80 текстовых сообщений на чат; изображения не сохраняются. Для нового запроса Cade ищет до пяти совпадающих фрагментов в прошлых чатах по словам и добавляет их в контекст модели. Поэтому найденные фрагменты отправляются выбранному API вместе с текущим запросом. Синхронизация с Gateway доступна отдельно по согласию пользователя: двусторонняя передача текстовых переписок выполняется вручную по локальной сети с токеном Gateway. Удалённая копия хранится в SQLite на ПК и не передаётся Strata.

Кнопка «Инкогнито» начинает отдельный чат в режиме без памяти: прошлые записи не ищутся, новые сообщения не сохраняются. Переключение режима начинает новый чат, чтобы случайно не перенести сообщения из обычного разговора в инкогнито и наоборот. Отключение общей памяти прекращает чтение и запись; уже сохранённые записи остаются на устройстве до явного удаления через настройки.

В настройках можно посмотреть количество сохранённых чатов, выключить память или удалить все локальные записи. Текущая версия использует локальный поиск по совпадению слов, а не семантическую/векторную индексацию.


## Полная очистка данных

В настройках есть действие «Полностью очистить все данные Cade». После дополнительного подтверждения оно:
- останавливает фоновый голосовой сервис;
- отменяет все ожидающие напоминания Cade и удаляет уведомления приложения;
- очищает локальную память чатов, заметки, задачи, настройки подключения и сохранённый API-токен;
- очищает внутренние файлы, кэш и базы данных приложения.

Перед очисткой можно отдельно отметить удаление синхронизированной копии переписок на ПК. Для этого нужен доступный Cade Gateway, локальный адрес Gateway и действующий токен. Если удалённая очистка завершится ошибкой, локальные данные не удаляются, чтобы пользователь мог повторить попытку. Без выбора этого пункта данные на ПК остаются нетронутыми.

Фотографии пользователя, контакты, события календаря и системные будильники не удаляются: Cade не владеет ими. Будильники и таймеры, созданные через системное приложение, также остаются. Android-разрешения (микрофон, контакты, календарь, уведомления) управляются системой и могут остаться выданными; при необходимости их можно отозвать в системных настройках приложения. После полной очистки настройки подключения нужно ввести заново, а запрос согласия на память появится при следующем запуске интерфейса.


## История чатов

Нажатие на название Cade в левом верхнем углу открывает боковую шторку истории. В ней можно искать сохранённые чаты, создавать новый чат, открывать прежние переписки, переименовывать и удалять их с телефона. Для сохранения и переключения истории требуется включённая локальная память; чаты инкогнито в список не попадают. Удаление чата из списка удаляет локальную копию на телефоне; синхронизированная копия на Gateway удаляется отдельно.


## Системные будильники и таймеры

Команды `set_alarm` и `set_timer` передаются системному приложению «Часы» через Android intents `ACTION_SET_ALARM` и `ACTION_SET_TIMER`. Cade запрашивает скрытый режим настройки с `EXTRA_SKIP_UI`; фактическое поведение зависит от приложения «Часы» и прошивки производителя. `show_alarms` открывает системный список будильников: Android не предоставляет Cade прямой доступ к внутреннему списку системных будильников.

Для `set_timer` Cade преобразует продолжительность из команды пользователя в секунды (например, «5 минут», «полчаса» или «1 час 30 минут»). Если продолжительность не указана или выходит за поддерживаемый диапазон, Cade задаёт уточняющий вопрос вместо запуска таймера. Системные будильники и таймеры принадлежат приложению «Часы» и не удаляются при очистке данных Cade.
