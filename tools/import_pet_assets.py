"""Pack selected desktop pet PNG frames and PSD exports for the Android renderer."""

import argparse
import json
import math
import wave
from pathlib import Path

import numpy as np
from PIL import Image


CANVAS_SIZE = (512, 768)
DESKTOP_BASELINE = 725
ARTWORK_HEIGHT = 689
EXPR_CANVAS_SIZE = (1024, 1536)
EXPR_DESKTOP_BASELINE = 1450
EXPR_ARTWORK_HEIGHT = 1378
DRAG = "拖拽_害羞蜷缩_空中循环"

# Android action ID, desktop action directory, frame subdirectory, loop.
MAID_CLIPS = (
    ("idle_blink", "待机_平静呼吸", "png", "loop"),
    ("idle_blush", "待机_脸红呼吸1", "png", "loop"),
    ("idle_blush_2", "待机_脸红呼吸2", "png", "loop"),
    ("idle_blush_3", "待机_脸红呼吸3", "png", "loop"),
    ("pickup", DRAG, "intro_png", "none"),
    ("airborne_loop", DRAG, "png", "loop"),
    ("landing", DRAG, "outro_png", "none"),
    ("ear_twitch", "互动_揉耳朵", "png", "none"),
    ("ear_wiggle", "互动_耳朵晃呀晃", "png", "none"),
    ("head_pat", "互动_被摸头蹭手", "png", "none"),
    ("headpat_enjoy", "互动_被摸头享受", "png", "none"),
    ("headpat_blush", "互动_享受摸头2", "png", "none"),
    ("cute_head_tilt", "情绪_可爱晃脑袋", "png", "none"),
    ("cheek_blush", "互动_蹭脸颊", "png", "none"),
    ("cover_face_peek", "互动_捂脸偷看", "png", "none"),
    ("chin_scratch", "互动_挠下巴享受", "png", "none"),
    ("shy_guard", "互动_害羞扯围裙", "png", "none"),
    ("shy_fidget", "互动_害羞扭捏", "png", "none"),
    ("blush_fidget", "互动_脸红扭捏", "png", "none"),
    ("tickle_wiggle", "互动_挠肚子缩身", "png", "none"),
    ("tail_swish", "互动_摸尾巴", "png", "none"),
    ("tail_shy", "互动_害羞摸尾巴", "png", "none"),
    ("paw_gesture", "互动_猫爪比划", "png", "none"),
    ("shake_ears", "情绪_抖耳朵", "png", "none"),
    ("soft_wave", "礼仪_轻柔招手", "png", "none"),
    ("bow_greet", "礼仪_鞠躬问好", "png", "none"),
    ("heart_hands", "互动_比心心", "png", "none"),
    ("happy_jump", "情绪_开心蹦跳", "png", "none"),
)

EXTRA_REPLY_CLIPS = (
    ("lean_clingy", "互动_粘人前倾", "png", "none"),
    ("happy_sway", "情绪_开心轻晃", "png", "none"),
    ("lonely_down", "情绪_孤单低落", "png", "none"),
    ("pour_tea", "家务_倒茶", "png", "none"),
    ("serve_tea", "家务_端茶", "png", "none"),
    ("keep_ledger", "家务_记账本", "png", "none"),
    ("sweep_floor", "家务_拿扫把扫地", "png", "none"),
    ("feather_duster", "家务_鸡毛掸子掸灰", "png", "none"),
    ("tidy_up", "待机_整理仪容", "png", "none"),
    ("stretch_lazy", "待机_伸懒腰", "png", "none"),
    ("sleepy_ears", "待机_犯困垂耳", "png", "none"),
    ("doze_nod", "待机_打瞌睡点头", "png", "none"),
    ("graceful_turn", "移动_优雅转身", "png", "none"),
    ("sleepy_walk", "移动_犯困拖步走", "png", "none"),
    ("light_jog", "移动_轻快小跑", "png", "none"),
)

EXPRESSIONS = {
    "neutral": "01_平静",
    "pout": "02_噘嘴",
    "blush": "03_脸红张嘴",
    "smile": "04_闭眼微笑",
}


def save_webp(image, output, relative, quality=95, method=4):
    path = output / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, format="WEBP", quality=quality, alpha_quality=100, method=method)
    return relative.as_posix()


def export_static(source, output, outfit):
    paths = {}
    for key, file in source.items():
        with Image.open(file) as original:
            rgba = original.convert("RGBA")
            artwork = rgba.crop(rgba.getchannel("A").getbbox())
            width = round(artwork.width * EXPR_ARTWORK_HEIGHT / artwork.height)
            artwork = artwork.resize((width, EXPR_ARTWORK_HEIGHT), Image.Resampling.LANCZOS)
            canvas = Image.new("RGBA", EXPR_CANVAS_SIZE)
            canvas.paste(artwork, ((canvas.width - width) // 2, EXPR_DESKTOP_BASELINE - EXPR_ARTWORK_HEIGHT))
            relative = Path(outfit) / "expressions" / f"{key}.webp"
            paths[key] = save_webp(canvas, output, relative, quality=96, method=4)
    return paths


def export_clips(desktop_root, output, config, clips_to_export=MAID_CLIPS + EXTRA_REPLY_CLIPS):
    base_fps = config["fps"]
    trim_ranges = config["clip_trim_ranges"]
    clips = {}
    for clip in clips_to_export:
        key, action, section, loop = clip
        frames = sorted((desktop_root / action / section).glob("*.png"))
        range_key = action if section == "png" else f"{action}/{section}"
        start, stop = trim_ranges.get(range_key, (0, len(frames)))
        selected = frames[start:stop]
        if len(selected) < 2:
            raise ValueError(f"缺少动作帧：{action}/{section}")
        fps = base_fps
        quality = 95
        if clip in EXTRA_REPLY_CLIPS:
            fps = min(base_fps, 16)
            length = max(2, round(len(selected) * fps / base_fps))
            selected = [selected[round(index * (len(selected) - 1) / (length - 1))]
                        for index in range(length)]
            quality = 89
        encoded = []
        for index, file in enumerate(selected):
            with Image.open(file) as original:
                if original.size != CANVAS_SIZE:
                    raise ValueError(f"动作画布尺寸和桌宠配置不一致：{file}")
                relative = Path("maid") / "actions" / key / f"{index:03d}.webp"
                encoded.append(save_webp(original.convert("RGBA"), output, relative, quality=quality, method=4))
        if section == "intro_png":
            seconds = max(0.5, config["drag_intro_target_sec"])
            fps = max(base_fps * 1.15, min(base_fps * 1.55, len(encoded) / seconds))
        elif section == "outro_png":
            seconds = max(0.6, config["drag_outro_target_sec"])
            fps = max(base_fps * 1.15, min(base_fps * 1.65, len(encoded) / seconds))
        clips[key] = {"frames": encoded, "fps": fps, "loop": loop}
        print(key, len(encoded), f"{fps:.2f} fps", flush=True)
    return clips


def export_voice(source, target, gain):
    sample_rate = 44100
    with wave.open(str(source), "rb") as voice:
        if voice.getsampwidth() != 2:
            raise ValueError(f"桌宠语音需要 16-bit PCM：{source}")
        samples = np.frombuffer(voice.readframes(voice.getnframes()), dtype="<i2")
        samples = samples.astype(np.float32).reshape(-1, voice.getnchannels()).mean(axis=1) / 32768
        rate = voice.getframerate()
    if rate != sample_rate and len(samples) > 1:
        count = round(len(samples) * sample_rate / rate)
        samples = np.interp(np.linspace(0, len(samples) - 1, count), np.arange(len(samples)), samples).astype(np.float32)
    fade_in = min(len(samples) // 3, int(sample_rate * 0.04))
    fade_out = min(len(samples) // 3, int(sample_rate * 0.09))
    if fade_in > 1:
        samples[:fade_in] *= 0.5 - 0.5 * np.cos(np.linspace(0, math.pi, fade_in, dtype=np.float32))
    if fade_out > 1:
        samples[-fade_out:] *= 0.5 + 0.5 * np.cos(np.linspace(0, math.pi, fade_out, dtype=np.float32))
    normalized = np.rint(np.clip(samples * gain, -1, 32767 / 32768) * 32768).astype("<i2")
    with wave.open(str(target), "wb") as voice:
        voice.setnchannels(1)
        voice.setsampwidth(2)
        voice.setframerate(sample_rate)
        voice.writeframes(normalized.tobytes())


def export_interaction_config(desktop_root, output, raw_output, manifest, config):
    desktop_to_android = {
        name: key for key, name, section, _ in MAID_CLIPS if section == "png" and name != DRAG
    }
    groups = config["pools"]["interactions"]
    fallback = ("情绪_抖耳朵", "互动_比心心")
    manifest["interaction_pools"] = {
        part: [desktop_to_android[name] for name in names]
        for part, names in groups.items()
    }
    manifest["fallback_interactions"] = [desktop_to_android[name] for name in fallback]
    manifest["blush_after_actions"] = [
        desktop_to_android[name] for name in config.get("blush_after_actions", [])
        if name in desktop_to_android
    ]
    manifest["blush_idle_pool"] = {
        desktop_to_android[entry["name"]]: entry.get("weight", 1)
        for entry in config["pools"]["idle_blush"]
    }

    # The original ears use two separate hit boxes. Preserve their priority over the head.
    maid = next(outfit for outfit in manifest["outfits"] if outfit["id"] == "maid")
    base_zones = {zone["part"]: zone for zone in maid["hit_zones"]}
    maid["hit_zones"] = []
    for part, spec in config["hitboxes_norm"].items():
        for x1, y1, x2, y2 in spec if isinstance(spec[0], list) else [spec]:
            maid["hit_zones"].append({
                **base_zones[part], "x": x1, "y": y1, "w": x2 - x1, "h": y2 - y1
            })

    dialogues = json.loads((desktop_root / "pet_dialogues.json").read_text(encoding="utf-8-sig"))
    voice_keys = {
        desktop_to_android[name]: name for names in (*groups.values(), fallback) for name in names
    }
    voice_keys.update({"pickup": f"{DRAG}:intro", "airborne_loop": f"{DRAG}:loop", "landing": f"{DRAG}:outro"})
    raw_output.mkdir(parents=True, exist_ok=True)
    gain = max(0.0, min(1.0, float(config.get("voice_volume", 1.0))))
    voices = {}
    for key, action in voice_keys.items():
        entries = []
        for index, row in enumerate(dialogues[action], start=1):
            name = f"pet_voice_{key}_{index:02d}"
            export_voice(desktop_root / row["wav"], raw_output / f"{name}.wav", gain)
            entries.append({
                "id": row["id"], "text": row["text"], "weight": row.get("weight", 1),
                "duration": row.get("duration", 1.2), "is_interjection": row.get("is_interjection", False),
                "resource": name,
            })
        voices[key] = entries
    (output / "interaction_voices.json").write_text(
        json.dumps(voices, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(f"Exported {sum(map(len, voices.values()))} PC voice entries at configured gain {gain}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--desktop-root", type=Path, required=True)
    parser.add_argument("--expressions", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--raw-output", type=Path, help="Defaults to the app res/raw alongside assets/")
    args = parser.parse_args()
    config = json.loads((args.desktop_root / "pet_actions_config.json").read_text(encoding="utf-8-sig"))
    template = json.loads((args.output / "manifest.example.json").read_text(encoding="utf-8"))
    template["canvas"].update(width=CANVAS_SIZE[0], height=CANVAS_SIZE[1])
    outfits = {entry["id"]: entry for entry in template["outfits"]}
    for outfit, suffix in (("maid", "女仆装"), ("casual", "默认服装")):
        source = {key: args.expressions / f"{name}_{suffix}.png" for key, name in EXPRESSIONS.items()}
        outfits[outfit].pop("canvas", None)
        outfits[outfit]["expressions"] = export_static(source, args.output, outfit)

    outfits["maid"]["actions"] = export_clips(args.desktop_root, args.output, config)
    casual = outfits["casual"]["expressions"]
    outfits["casual"]["actions"] = {
        "idle_blink": {
            "frames": [casual["neutral"]] * 38 + [casual["smile"]] * 2,
            "fps": 10,
            "loop": "loop",
        }
    }
    for key, desktop_name, *_ in MAID_CLIPS + EXTRA_REPLY_CLIPS:
        template["action_aliases"].setdefault(desktop_name, key)
    template["action_aliases"].update(
        {
            "headpat_nuzzle": "head_pat",
            "ear_rub": "ear_twitch",
            "cheek_nuzzle": "cheek_blush",
            "shy_apron": "shy_guard",
            "belly_tickle": "tickle_wiggle",
            "tail_touch": "tail_swish",
        }
    )
    export_interaction_config(
        args.desktop_root, args.output, args.raw_output or args.output.parent.parent / "res/raw", template, config
    )
    target = args.output / "manifest.json"
    target.write_text(json.dumps(template, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(target)


if __name__ == "__main__":
    main()
