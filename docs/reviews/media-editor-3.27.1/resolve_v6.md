# EGM resolve — ревью Linus (раунд 1, docs-only) → v7

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v6 → v7)
- **Ревью:** Linus, карточка `t_0cf93570`, вердикт `request_changes` (1 остаток
  Major + 3 Minor-остатка; новый EGM-раунд и код-гейт не требовались)
- **Проверено по репо:** `composeApp/src/commonMain/.../MediaCanvas.kt:906-907,951-952`
  (`FlipToFront`/`FlipToBack` для `BringForward`/`SendBack`),
  `material-icons-extended-desktop-1.7.3.jar` (наличие классов
  `KeyboardDoubleArrowUpKt`/`KeyboardDoubleArrowDownKt`).

## Закрытие дефектов ревью

| ID (ревью Linus) | Severity | Что сделано в v7 | Статус |
|---|---|---|---|
| Дефект 1 — остаток R5-I-M6 | Major | §6.5: противоречащий абзац `newProject()` («сохраняет текущий через `saveProjectNow()` (новая запись)») переписан под единое правило §6.5 (`:649-655`): именованный проект — `store.save(activeProjectId, snapshot)` (перезапись файла), `ACTIVE_ID` — `saveProjectNow()`; затем `beginProjectSession()`, очистка, `activeProjectId = ACTIVE_ID`. Противоречие с S2.4, W7, тестами W7 и критерием 7 снято. | Закрыто |
| Дефект 2 — остаток R5-I-M1 | Minor | Критерий 14 (§9): «zip «с медиа»» убран из списка содержимого `docs/features/media-studio.md` (zip вынесен в OQ-10, вне 3.27.1). | Закрыто |
| Дефект 3 — остаток R5-I-m1 | Minor | Выбрано по одному варианту (zero-decision): (а) `MediaProjectSheet` — `LazyColumn` с `weight(1f, fill = false)` (`heightIn` убран); (б) W5 — иконки `Icons.Filled.KeyboardDoubleArrowUp`/`KeyboardDoubleArrowDown` (`VerticalAlignTop/Bottom` убран), добавлены в список исключений критерия 16 и W13; (в) W12 — успех через счётчик `_fileOpDone: MutableStateFlow<Int>` + `val fileOpDone: StateFlow<Int>`, `LaunchedEffect(fileOpDone)` (`lastFileOpOk` убран); `fileOpDone` добавлен в §6.4 и W12. | Закрыто |
| Дефект 4 — числа в `resolve_v5.md` | Minor | Раздел «Сходимость и ограничения» приведён к таблице отчёта: R1 2/21/18, R2 1/11/12, R3 0/7/12, R4 0/10/12, R5 0/7/13; утверждение о монотонном сокращении Major снято (тренд 7 → 10 → 7). Ложные отметки о закрытии в строках R5-I-M6 / R5-I-m1 исправлены. | Закрыто |

## Изменённые файлы v7

- `docs/designs/media-editor-ux-3.27.1.md`: шапка (v7, история ревизий), §6.4
  (`fileOpDone`), §6.5 (`newProject()`), §9 критерий 14 (без zip), критерий 16
  (исключения иконок), §12 `MediaProjectSheet` (`weight`), W5 (иконки overflow),
  W12 (`fileOpDone`), W13 (исключение `KeyboardDoubleArrowUp/Down`).
- `docs/reviews/media-editor-3.27.1/resolve_v5.md`: числа сходимости, правдивые статусы
  R5-I-M6 / R5-I-m1.
- `docs/reviews/media-editor-3.27.1/consolidated_review_report.md`: ссылки v6 → v7,
  статус ревью Linus.
- `docs/reviews/media-editor-3.27.1/resolve_v6.md`: этот файл.

## Сходимость и ограничения

- Правки — точечные (единицы строк), новый EGM-раунд не проводился (лимит 5 остаётся
  в силе; решение Archi «принять v6» зафиксировано в треде карточки и отчёте §1).
- Код приложения не менялся; приложение не запускалось.
