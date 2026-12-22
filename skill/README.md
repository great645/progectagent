# 中文毕业设计论文 Skill 下载集合

本目录只保存各项目的源码克隆，**尚未安装到 DSH**，也未改动原论文模板。

目标模板：`..\docs\2027届软件工程专业论文模版（软件开发方向）.docx`

## 推荐核心

| 目录 | 定位 | 来源 | 版本 | 许可 |
|---|---|---|---|---|
| `research-writing-skill` | 中文论文写作总引擎：知识库、规划、逐章写作、文献、去 AI 味、模板交付 | https://github.com/Norman-bury/research-writing-skill | `4839eab` | MIT |
| `codex-academic-paper-skills` | 软件工程本科论文专项：`academic-paper-strategist` + `academic-paper-composer` | https://github.com/AAASS554/codex-academic-paper-skills | `81f0a9a` | MIT |
| `aigc-reduce` | 中英文学术降 AIGC / 降重，带扫描脚本和事实闸门 | https://github.com/xiaofenggan01/aigc-reduce | `40e0d2d` | MIT |
| `docx-skill-4-cn-paper` | 中文 Word 排版与编辑（`docx-editor-cn`） | https://github.com/Gostyan/docx-skill-4-cn-paper | `e3b2f7e` | MIT |

## 备选 / 上一轮候选

| 目录 | 定位 | 来源 | 版本 | 许可 |
|---|---|---|---|---|
| `chinese-thesis-workbench-skill` | 本科论文标准化交付工作台，含模板/批注/证据/质量检查 | https://github.com/ZyhSechub/chinese-thesis-workbench-skill | `1dac3f8` | MIT |
| `lunwen-skill` | 本科计科一键论文初稿，含流程图、ER 图、截图和 Word | https://github.com/Doryoku1223/lunwen-skill | `b8dd108` | MIT |
| `graduate-thesis-polish-and-write-skill` | 中文理工科毕业论文写作/审校（`thesis-polish`） | https://github.com/lmcggg/graduate-thesis-polish-and-write-skill | `dc35ec5` | MIT |
| `thesis-creator` | 本科论文全流程系统（选题到导出，功能重） | https://github.com/Stars-OC/thesis-creator | `edf95df` | MIT |
| `humanizer-zh-academic` | 轻量中文学术去 AI 味 | https://github.com/redbaronyyyyy-eng/humanizer-zh-academic | `50e11af` | MIT |
| `AIGC-Detector-Rewriter-Skill` | 偏保守的中英文论文 AIGC 风险改写 skill | https://github.com/Moonlit-Pages/AIGC-Detector-Rewriter-Skill | `84f93cd` | Apache-2.0 |

## 插件 / 需适配参考

| 目录 | 说明 | 来源 | 版本 | 许可 |
|---|---|---|---|---|
| `dsh-plugin-bio-thesis` | DSH 原生论文模板插件，能保留 Word 模板样式、分节和横向宽表；但面向生物类论文和 67 项生科自查，**不能直接用于软件工程模板**，可作为自建模板适配器的参考 | https://github.com/Spark-xY6/dsh-plugin-bio-thesis | `da19c8a` | MIT |

## 使用提醒

- 这些最初用 `--depth 1` 浅克隆下载；为了让全部文件随主仓库一起推送，已移除各子目录内的 `.git` 元数据。需要更新时请按上表 GitHub 地址重新克隆或替换对应目录。
- 安装前先看各目录的 `README.md` 和 `SKILL.md`，不要只复制单个 `SKILL.md`；很多 skill 依赖 `references/`、`scripts/`、模板和共享目录。
- `codex-academic-paper-skills` 下有两个 skill，位于 `skills/academic-paper-strategist/` 和 `skills/academic-paper-composer/`。
- `research-writing-skill` 是总入口 skill，内部还有 10 个子模块，位于 `skills/`。
- `dsh-plugin-bio-thesis` 的学校模板处理能力适合参考，但其专业规则不适合直接套用到本目标模板。
- 东软这份 2027 模板仍需本地模板适配层（Word COM / python-docx / OOXML）来完成无损回填、目录更新和成稿检查。
