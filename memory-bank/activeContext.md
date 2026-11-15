# AgentSpawn — Active Context
_Last updated: 2026-11-15T19:31_

## Proje Özeti
Kotlin/Ktor + Compose Multiplatform (Web/JS) projesi.  
AI coding agent'larını (Cursor, Claude Code) REST HTTP servisine saran, web UI üzerinden yönetilen bir orchestration aracı.

---

## ✅ Tamamlanan Özellikler (Bu Session)

### 1. SSE Event-Driven Refactor
- **Önce:** ChatViewModel her 10sn'de bir `/agents/status` polling yapıyordu → server'da sürekli CLI fork
- **Sonra:** `GET /agents/events` SSE endpoint, `AgentLifecycleEvent` (Created / StatusChanged / ProviderAuthChanged) yayıyor
- **Dosyalar:**
  - `shared/.../api/AgentLifecycleEvent.kt` _(yeni)_
  - `AgentStreamHub.kt` → `lifecycleEvents: MutableSharedFlow`, `emitLifecycle()`, `subscribeLifecycle()`
  - `AgentService.kt` → lifecycle event emit
  - `AgentRoute.kt` → `sse("events")`
  - `Client.kt` → `streamLifecycleEvents(): Flow<AgentLifecycleEvent>`
  - `ChatViewModel.kt` → `observeLifecycle()` + `handleLifecycleEvent()`

### 2. Agent Cancel / Abort
- `POST /agents/{id}/cancel` → SIGTERM ile process durdurma
- **Dosyalar:**
  - `ProcessBuilderExt.kt` → `CancellationException` catch → `process.destroy()`
  - `AgentService.kt` → `activeJobs: ConcurrentHashMap<String, Job>`, `cancel(id)`
  - `AgentRoute.kt` → `POST /agents/{id}/cancel`
  - `Client.kt` → `cancelAgent(id)`
  - `ChatViewModel.kt` → `onCancelAgent()`
  - `StatusLine.kt` → `isChatRunning` iken Cancel butonu göster

### 3. Human-in-the-Loop (autoCommit flag + Diff Review + Approve/Reject)
- `autoCommit: Boolean = true` → false ise ajan kod yazar, durur, kullanıcı diff görür, onaylarsa commit/push/PR
- Yeni `AgentStatus.AWAITING_APPROVAL` state
- **Dosyalar:**
  - `shared/.../api/AgentStatus.kt` → `AWAITING_APPROVAL` eklendi
  - `shared/.../api/CreateAgentRequest.kt` → `val autoCommit: Boolean = true`
  - `shared/.../api/ResumeAgentRequest.kt` → `val autoCommit: Boolean = true`
  - `shared/.../api/AgentDiffDto.kt` _(yeni)_ → `AgentDiffDto(id, diff, hasChanges)` + `ApproveAgentRequest`
  - `GitCli.kt` → `diff(workSpace)` metodu
  - `GithubService.kt` → `diff(id)`
  - `AgentService.kt` → `executeAgentCoding()`, `commitPushAndCreatePr()`, `diff()`, `approve()` metodları
  - `AgentRoute.kt` → `GET /agents/{id}/diff`, `POST /agents/{id}/approve`
  - `Client.kt` → `getAgentDiff()`, `approveAgent()`
  - `ChatUiState.kt` → `MessageState.diff`, `isDiffLoading`, `isDiffExpanded`, `isApproving`
  - `ChatViewModel.kt` → `onToggleAutoCommit()`, `loadDiff()`, `onApproveAgent()`
  - `StatusLine.kt` → "Auto-PR: On/Off" toggle chip
  - `ChatRoute.kt` → `ApprovalCard` composable, diff görüntüleme
  - `ChatDrawer.kt` → `AWAITING_APPROVAL` → `PauseCircleOutline` ikonu

### 4. Branch Auto-Generation
- `targetBranch` alanı artık **otomatik doldurulur** — `feature/{slug}-ai-{NNN}` pattern
- **Pattern:** `feature/add-login-screen-ai-042` (ilk 3 prompt kelimesi + timestamp % 1000)
- **Dosyalar:**
  - `ChatViewModel.kt`:
    - `generateBranchName(prompt)` → companion object'te static util
    - `onInputChange()` → prompt yazarken branch preview auto-güncellenir
    - `loadBranches()` → repo+branch seçilince boşsa auto-fill
    - `onRegenerateBranch()` → 🔄 refresh action
    - `create()` → `targetBranch` boşsa auto-generate fallback
  - `StatusLine.kt`:
    - `StatusLineActions`'a `onRegenerateBranch: () -> Unit` eklendi
    - `TargetBranch` composable → 🔄 `IconButton(Refresh)` + placeholder güncellendi
  - `ChatRoute.kt` → `statusLineActions`'a `viewModel::onRegenerateBranch` bağlandı

---

## 🏗 Proje Mimarisi

```
AgentSpawn/
├── server/              # Ktor backend (JVM)
│   └── features/agent/
│       ├── AgentService.kt      # Core iş mantığı
│       ├── AgentRoute.kt        # HTTP endpoints
│       ├── AgentStreamHub.kt    # SSE stream yönetimi
│       └── AgentRepository.kt  # DB CRUD
├── shared/              # KMP shared models
│   └── api/
│       ├── AgentDto.kt
│       ├── AgentStatus.kt       # PENDING/RUNNING/AWAITING_APPROVAL/COMPLETED/FAILED/CANCELLED
│       ├── AgentLifecycleEvent.kt
│       ├── AgentDiffDto.kt
│       ├── CreateAgentRequest.kt
│       └── ResumeAgentRequest.kt
└── composeApp/          # Compose Multiplatform (Web/JS)
    └── ui/features/chat/
        ├── ChatViewModel.kt     # State yönetimi
        ├── ChatUiState.kt       # UI state modelleri
        ├── ChatRoute.kt         # Composable ekran
        ├── StatusLine.kt        # Alt toolbar
        └── ChatDrawer.kt        # Sol panel (agent listesi)
```

---

## 🔌 REST API Özeti

| Method | Endpoint | Açıklama |
|--------|----------|----------|
| GET | `/agents` | Tüm agent'ları listele |
| POST | `/agents` | Yeni agent oluştur |
| GET | `/agents/{id}` | Agent detayı + geçmiş |
| POST | `/agents/{id}/resume` | Devam ettir |
| POST | `/agents/{id}/cancel` | İptal et (SIGTERM) |
| GET | `/agents/{id}/stream` | SSE: live run stream |
| GET | `/agents/events` | SSE: lifecycle events |
| GET | `/agents/{id}/diff` | Diff görüntüle |
| POST | `/agents/{id}/approve` | Onayla → commit/push/PR |
| GET | `/agents/{provider}/status` | Provider login durumu |

---

## ✅ Son Build Durumu
```
:server:compileKotlin          ✅ SUCCESS
:composeApp:compileKotlinJs    ✅ SUCCESS
:server:test                   ✅ SUCCESS
```
**Tarih:** 2026-11-15 19:31

---

## 🚧 Bilinen Uyarılar (Hata Değil)
- `TabRow` → `PrimaryTabRow` deprecation (CustomizeScreen.kt:68)
- `LocalClipboardManager` → `LocalClipboard` deprecation (OnboardingRoute.kt:66)
- 3x `@OptIn(ExperimentalSerializationApi)` (shared modeller)

---

## 📋 Potansiyel Sonraki Adımlar
- [ ] Reject flow → `POST /agents/{id}/reject` endpoint (AWAITING_APPROVAL → CANCELLED)
- [ ] `ApprovalCard`'da custom commit message / PR title inputu
- [ ] Deprecation uyarılarını gider
- [ ] E2E test: provision → AWAITING_APPROVAL → approve flow
