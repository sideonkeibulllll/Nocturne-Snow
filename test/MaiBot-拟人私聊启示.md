# MaiBot 拟人聊天经验 → Nocturne Snow（私聊陪伴版）

> 调研对象：`D:\Program Files\MaiBot OneKey`（MaiBot v1.0.10 `src/maisaka` + SnowLuma 管理台 + NapCat 适配器）
> 场景修正：**单人私聊、自用、陪伴向**。不需要群聊那套"该不该插话/别话痨"的门控；重点是 **主动陪伴** 和 **真人回复感**。
> 日期：2026-12-25

---

## 1. 先说结论

MaiBot 的价值不在"提示词写得多好"，而在于把「像人」拆成了可落地的东西：

1. **回复之后还有一层后处理**（分段、打字延迟、错别字）—— 这是"真人感"最大的性价比来源，且几乎零成本。
2. **口癖/表达是学出来、存起来、每轮抽出来用的**，不是靠模型临场发挥。
3. **记忆是分层的**（画像 ≤900 字注入 + 长期摘要"聊天回想" + 可选向量召回），不是把整段历史塞 prompt。
4. **回复效果有回访指标**（用户有没有继续聊、有没有纠正、是否恐怖谷），可用来调参。
5. 它的 `idle_backoff`（连续无动作时指数退避）思路 **反过来用** 就是"主动陪伴"的节奏器。

群聊专用的部分（回复必要性评分、存在感惩罚、频率门控）**直接放弃**，私聊里反而是"不秒回也要回"的场。

---

## 2. 直接可抄的机制（附 MaiBot 出处）

| 模块 | MaiBot 实现 | 私聊怎么用 |
|---|---|---|
| 分段发送 | `src/maisaka/builtin_tool/reply.py` 把回复拆成 `reply_sequences` 逐条发；`max_split_num` 限条数 | 一次回复拆 1～3 条短气泡，禁止一大段 |
| 打字时长 | `src/chat/utils/utils.py::calculate_typing_time`：中文 0.3s/字、英文 0.15s/字、单字 ×3、末尾 +0.3s 回车、表情固定 1s | 发送前按字数 `await sleep`，前一条发出、后一条先显示"正在输入…" |
| 错别字 | `src/chat/utils/typo_generator.py`（拼音 + 字频；参数：`error_rate` 单字替换、`tone_error_rate` 声调错、`word_replace_rate` 整词替换） | 每人格配 `typo_rate` 0.5%～3%；可配"发错→撤回→重发" |
| 引用/回复 | `reply` 工具 `set_quote`（仅第一条带引用） | 长对话里偶尔引用对方某句，像真人翻上去回 |
| 口癖/语言风格 | `src/learners/expression_learner.py` + `prompts/zh-CN/learn_style.prompt`：学成「当 AAAA 时，可以 BBBB」；`expression_vector_index.py` / `maisaka_expression_selector.py` 选表达 | 每个 npc 一份"口癖库"（situation→style），每轮直抽 0～1 条注入生成 |
| 黑话/新词 | `jargon_learner.py` / `jargon_miner.py` / `jargon_context_matcher.py` | 给用户看"她这周学会的新词"，成长感强 |
| 场景→行为 | `src/learners/behavior_learner.py` / `behavior_pattern_store.py` / `behavior_scenario.py`（带 observed/self_reflection 与反馈更新） | 做成"她懂你"策略表：累→先共情不支招；哈哈→可吐槽/斗图；深夜→更短更慢 |
| 人物画像 | `src/person_info/person_info.py::Person`（`memory_points`、`know_times`、`know_since`、群名片）；`src/maisaka/memory/person_profile.py`（`PROFILE_QUERY_LIMIT=4`、`PROFILE_TEXT_MAX_CHARS=900` 注入上限） | 每联系人一张「记忆卡」≤600 字，只挑高相关条目注入 |
| 长期回忆 | `src/maisaka/memory/mid_term.py`（"聊天回想"：历史摘要 + recall_cues 召回） | 每晚/每周离线摘要成"共同记忆"，下次聊到相关线索时注入一句 |
| 效果回访 | `src/maisaka/reply_effect/`（`tracker.py` / `scoring.py` / `models.py`）：`continue_2turns`、`next_user_sentiment`、`user_expansion`、`no_correction`、`no_abort`；rubric：`social_presence`/`warmth`/`competence`/`appropriateness`/`uncanny_risk` | 本地埋点"是否回、回了几个字、是否纠正/撤回"，离线调延迟/错字/长度参数 |
| 人设分阶段 | `maisaka_chat.prompt` 用 `{identity}` 做决策；`maisaka_replyer.prompt` 用 `{identity}` 生成，强调"日常且口语化" | 人格卡拆成：语气/口头禅/雷区/作息/话痨度/延迟系数，不要一段长描述 |
| 可解释调试 | `maisaka` 的 reasoning / `detail` 字符串；SnowLuma 管理台 | 做个"她为什么这么回"调试页，调教 npc 用 |

---

## 3. 主动陪伴：MaiBot 没有现成的，但可以反着用

MaiBot 的 `src/maisaka/idle_backoff.py` 是「连续空闲 → 指数退避 → 别烦用户」。私聊陪伴要的是 **反过来的驱动**，建议单独做一层「陪伴调度器」：

- **亲密度/状态机**：每个 npc 有 `energy`（倦怠）、`missing`（想念值，随时间涨）、`mood`。`missing` 到阈值才会想主动找你。
- **活跃时段**：按人格设定作息（夜里话少/不回，早上可能冒一句），别 24h 无缝骚扰。
- **触发源**（按人格权重）：
  1. 定时/冷不丁开口（今日晨间、午休、睡前）
  2. 事件：手机亮屏、多日未聊、周末、节日、天气（需要权限/网络）
  3. 记忆钩子：画像里带日期的约定（"周二面试"、"明天要早起"）→ 当天主动问
  4. 话题种子：最近共同记忆里没聊完的尾巴
- **克制机制**（借 MaiBot 能量）：
  - 连续 2 次主动没被回 → 指数退避（2^n 秒/分钟，到上限）；用户回任意内容立即 `reset()`
  - 同一话题/口头禅冷却表，防复读
  - 注入不进对话历史太多，防"查户口"感
- **主动消息也走同一套拟真发送层**：一样分段、一样延迟、一样可撤回。

> 接 `Planner` 的可选动作集：`reply`（回当前）、`initiate`（主动开话题）、`wait`（等会儿再说）、`no_action`。私聊里把 `initiate` 从工具里放开即可，不用抄群聊门控。

---

## 4. 「真人回复感」清单（手机端必做）

- [ ] 回复拆 1～3 条气泡，每条 5～25 字，禁用 markdown / 编号列表 / 长段落
- [ ] 「正在输入…」时长按字数算（中文 ~0.3s/字，封顶 4～6 秒），多气泡间有 0.5～2s 间隔
- [ ] 标点随性：句末常无标点、偶尔省略号、语气词（啊/嘛/诶/啦）
- [ ] 口癖注入 0～1 条，**不连续两轮用同一条**
- [ ] 偶尔引用对方一句（`set_quote`），有时直接回不用引用
- [ ] 深夜 23:00 后：更短、更慢、可能不回
- [ ] 情绪：累/难过时先共情，不甩建议、不列 1234
- [ ] 硬禁：`作为AI`、`我理解你的感受` 类套话、每次都反问"还有什么可以帮你"
- [ ] 可选：表情包（本地图库，不要每轮都发）、语音条（TTS）、发错撤回

---

## 5. 架构建议（轻盈版）

```
用户输入 (本地伪微信)
  → 上下文拼装：人格卡 + 记忆卡(top-k) + 最近N条 + 口癖(0~1) + 当天事件
  → 单次 LLM 调用（或两段：短JSON决策→主生成）
  → 后处理：拆气泡 / 计划 typing 时长 / 错别字 / 可选撤回
  → 逐条发送（先"正在输入…"再出气泡）
  → 异步：写消息日志 → 记忆更新 → 效果埋点(是否回/多久回)
  → 陪伴调度器（定时/事件）→ 触发 initiate 走同一条链路
```

- 存储：本地 SQLite（`contacts` / `messages` / `personas` / `memory_cards` / `expressions` / `proactive_logs`）；记忆卡与摘要直接存文本即可。
- 模型：私聊内容量小，单次调用就够；要稳再多一段 Lite 决策（话题/情绪/条数）。
- 不抄：`A_memorix` 向量库、插件系统、多平台 Adapter、WebUI 壳、群聊门控与存在感惩罚。

---

## 6. 三重人格 / 多 npc 隔离点

每个 npc profile 独立字段建议：`name` / `persona_card` / `voice_sample`（口癖风格）/ `typo_rate` / `typing_multiplier` / `reply_len_pref` / `split_pref` / `active_hours` / `proactive_drive`（主动度）/ `memory_cards` / `expression_pool`。
切换人格等于切换整份 profile + 独立记忆库，避免串味。

---

## 7. 待办 / 未验证

- [ ] `test/` 目前为空，项目骨架（Android/Flutter 选型）未定，需与主人确认后开工。
- [ ] 主动陪伴的推送：Android 定时唤醒需 WorkManager/前台服务，近年限制定向优化（电池）要实测。
- [ ] `typo_generator` 用的 `depends-data/char_frequency.json` 可参考但不必搬全（字频数据体积需评估）。
- [ ] 效果埋点的 `uncanny_risk` 需要标定阈值，先攒真实数据再调。
