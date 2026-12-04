# `assets/pet_assets/manifest.json` 素材包字段说明

当导入正式分帧桌宠立绘包时，请将素材放进 `app/src/main/assets/pet_assets/`，并将 `manifest.example.json` 复制改名为 `manifest.json` 后填入相对路径。若未提供 `manifest.json`，或缺少某套服装/表情/动作，App 会自动使用内置的女仆装与居家私服占位立绘正常运行。

## 顶层字段
- `version`: 整数，当前协议版本 `1`。
- `canvas`: 默认统一画布与锚点配置，确保换装与切表情时脸部和脚部位置不跳动：
  - `width` / `height`: 画布像素尺寸（例如 `2894` × `4093`）。
  - `anchor_x` / `anchor_y`: 归一化锚点坐标（`0.5, 1.0` 表示底部居中对齐）。
- `action_aliases`: 键值映射，将电脑端 V3 或自定义动作名映射到本机 `actions` 中的动作 ID（例如 `"headpat": "head_pat"`）。
- `outfits`: 服装数组，每项包含：
  - `id`: 服装 ID（如 `"maid"`、`"casual"`）。
  - `label`: 展示名。
  - `default_expression`: 默认表情 ID（如 `"neutral"`）。
  - `canvas`: 可选，覆盖顶层统一画布与锚点。
  - `expressions`: 表情 ID 到静态图相对路径的映射（支持字符串或 `{"image": "..."}`），路径相对于 `assets/pet_assets/`。
  - `actions`: 动作 ID 到帧动画的映射：
    - `frames`: 相对路径数组（按播放顺序排列）；若仅单张图可用 `image`。
    - `fps`: 帧率（`1..60`，默认 `24`）。
    - `loop`: `"none"`（播一次）、`"loop"`（循环）或 `"ping_pong"`（首尾乒乓循环）。
  - `hit_zones`: 归一化部位命中区数组（按匹配优先级排序，建议 `ears` 排在 `head` 之前）：
    - `part`: `ears` | `head` | `cheek` | `chest` | `belly` | `tail`
    - `label`: 部位中文标签
    - `x`, `y`, `w`, `h`: 归一化 `[0.0..1.0]` 矩形坐标（自动随立绘位置、比例和服装缩放变换）
    - `reaction_action`: 双击触发的动作 ID
