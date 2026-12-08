#!/usr/bin/env python3
"""
Automated Comprehensive Benchmark Runner & Archiver for Compose Multiplatform.

Orchestrates automated execution across all benchmark platforms and modes:
- Platforms: desktop, macos, wasm-sdl, wasmtime-wasm-sdl, wasm-web
- Execution Suites:
    * simple_all / simple_single
    * real_all / real_single
    * startup_all / startup_single
    * vsync_emulation_all / vsync_emulation_single
- Automatically captures JSON result artifacts and organizes them into
  `benchmarks/multiplatform/benchmarks/benchmarks_results/<platform>/<suite>/<run_folder>`.

Special constraints:
- `wasmtime-wasm-sdl`: Only executes in `single` (isolated process) mode and excludes `TextLayout` to prevent Out-Of-Memory (OOM).
"""

import argparse
import glob
import os
import re
import shutil
import subprocess
import sys
import time

ALL_BENCHMARKS = [
    "AnimatedVisibility",
    "CanvasDrawing",
    "HeavyShader",
    "LazyGrid",
    "LazyGrid-ItemLaunchedEffect",
    "LazyGrid-SmoothScroll",
    "LazyGrid-SmoothScroll-ItemLaunchedEffect",
    "LazyList",
    "MultipleComponents",
    "MultipleComponents-NoVectorGraphics",
    "TextLayout",
    "VisualEffects"
]

SUPPORTED_PLATFORMS = [
    "desktop",
    "macos",
    "wasm-sdl",
    "wasmtime-wasm-sdl",
    "wasm-web"
]

DEFAULT_SKIKO_ADDON_PATHS = [
    os.path.expanduser("~/projects/skiko/samples/SkiaNonWebSample/native-skiko/build/Release/native_skiko.node"),
    os.path.expanduser("~/projects/compose-multiplatform/benchmarks/multiplatform/benchmarks/runtimes/native-skiko/build/Release/native_skiko.node")
]

SUITE_CONFIGS = {
    "simple_all": {
        "modes": "simple",
        "warmupCount": 100,
        "frameCount": 1000,
        "single": False,
        "extra_args": []
    },
    "simple_single": {
        "modes": "simple",
        "warmupCount": 100,
        "frameCount": 1000,
        "single": True,
        "extra_args": []
    },
    "real_all": {
        "modes": "real",
        "warmupCount": 0,
        "frameCount": 1000,
        "single": False,
        "extra_args": []
    },
    "real_single": {
        "modes": "real",
        "warmupCount": 0,
        "frameCount": 1000,
        "single": True,
        "extra_args": []
    },
    "startup_all": {
        "modes": "startup",
        "warmupCount": 0,
        "frameCount": 30,
        "single": False,
        "extra_args": []
    },
    "startup_single": {
        "modes": "startup",
        "warmupCount": 0,
        "frameCount": 30,
        "single": True,
        "extra_args": []
    },
    "vsync_emulation_all": {
        "modes": "vsync_emulation",
        "warmupCount": 0,
        "frameCount": 1000,
        "single": False,
        "extra_args": ["targetFps=120"]
    },
    "vsync_emulation_single": {
        "modes": "vsync_emulation",
        "warmupCount": 0,
        "frameCount": 1000,
        "single": True,
        "extra_args": ["targetFps=120"]
    }
}

def get_compose_version(benchmarks_dir):
    toml_path = os.path.join(benchmarks_dir, "gradle", "libs.versions.toml")
    if os.path.isfile(toml_path):
        with open(toml_path, "r", encoding="utf-8") as f:
            content = f.read()
            m = re.search(r'compose-multiplatform\s*=\s*"([^"]+)"', content)
            if m:
                return m.group(1)
    return "1.11.1"

def find_native_skiko():
    env_val = os.environ.get("SKIKO_NATIVE_GL_ADDON")
    if env_val and os.path.isfile(env_val):
        return os.path.abspath(env_val)
    for p in DEFAULT_SKIKO_ADDON_PATHS:
        if os.path.isfile(p):
            return os.path.abspath(p)
    return None

def determine_next_run_dir(target_suite_dir, platform, version, suite_name, config):
    os.makedirs(target_suite_dir, exist_ok=True)
    existing_entries = [d for d in os.listdir(target_suite_dir) if os.path.isdir(os.path.join(target_suite_dir, d))]
    
    # Check max existing run number
    max_run = 0
    for entry in existing_entries:
        m = re.search(r'_run(\d+)$', entry)
        if m:
            max_run = max(max_run, int(m.group(1)))
    next_run = max_run + 1

    if platform in ("desktop", "macos"):
        folder_name = f"{version}_run{next_run}"
    else:
        # wasm-sdl / wasmtime-wasm-sdl naming convention
        granularity = "single" if config["single"] else "all"
        cond = f"{config['frameCount']}x{config['warmupCount']}"
        modes_tag = f"modes-{config['modes']}"
        save_tag = "saveStatsToJSON-true"
        extra_tags = [save_tag]
        for arg in config["extra_args"]:
            extra_tags.append(arg.replace("=", "-"))
        extra_str = "_".join(extra_tags)
        folder_name = f"{version}_{granularity}_{cond}_{modes_tag}_{extra_str}_run{next_run}"
        
    return os.path.join(target_suite_dir, folder_name), next_run

def get_archive_dirs(benchmarks_dir, platform):
    names = [platform]
    if platform in ("wasmtime-wasm-sdl", "wasm-sdl-wasmtime"):
        names = ["wasm-sdl-wasmtime", "wasmtime-wasm-sdl"]
    elif platform in ("wasm-sdl", "wasm_sdl"):
        names = ["wasm-sdl", "wasm_sdl"]
    elif platform in ("wasm-web", "wasm_web", "web"):
        names = ["web", "wasm-web", "wasm_web"]
    base_arch = os.path.join(benchmarks_dir, "benchmarks", "build", "benchmarks", "archive")
    return [os.path.join(base_arch, name) for name in names]

def run_suite_for_platform(
    platform,
    suite_name,
    config,
    benchmarks_dir,
    output_base_dir,
    compose_version,
    native_skiko,
    benchmark_filter=None,
    dry_run=False
):
    print("\n" + "=" * 80)
    print(f"RUNNING SUITE: Platform='{platform}', Suite='{suite_name}'")
    print("=" * 80)

    # Validate platform constraints
    if platform == "wasmtime-wasm-sdl":
        if not config["single"]:
            print(f"[SKIP] wasmtime-wasm-sdl only supports single (isolated) execution to prevent OOM. Skipping '{suite_name}'.")
            return True

    # Determine benchmarks to run
    benchmarks_to_run = list(ALL_BENCHMARKS)
    if platform == "wasmtime-wasm-sdl":
        # Exclude TextLayout on wasmtime due to memory constraints
        if "TextLayout" in benchmarks_to_run:
            benchmarks_to_run.remove("TextLayout")
            print("[INFO] Excluded 'TextLayout' from wasmtime-wasm-sdl to prevent OOM.")

    if benchmark_filter:
        benchmarks_to_run = [b for b in benchmarks_to_run if b in benchmark_filter]

    if not benchmarks_to_run:
        print("[WARN] No matching benchmarks to run.")
        return True

    # Prepare directories
    reports_dir = os.path.join(benchmarks_dir, "benchmarks", "build", "benchmarks", "json-reports")
    arch_dirs = get_archive_dirs(benchmarks_dir, platform)
    target_suite_dir = os.path.join(output_base_dir, platform, suite_name)
    target_run_dir, run_index = determine_next_run_dir(target_suite_dir, platform, compose_version, suite_name, config)

    print(f"Target Output Folder: {target_run_dir}")
    print(f"Benchmarks ({len(benchmarks_to_run)}): {', '.join(benchmarks_to_run)}")

    if dry_run:
        print("[DRY RUN] Would execute suite and copy JSON results.")
        return True

    def clean_temporary_outputs():
        if os.path.exists(reports_dir):
            for f in glob.glob(os.path.join(reports_dir, "*.json")):
                try:
                    os.remove(f)
                except OSError:
                    pass
        for ad in arch_dirs:
            if os.path.exists(ad):
                try:
                    shutil.rmtree(ad)
                except OSError:
                    pass

    # Clean prior to run
    clean_temporary_outputs()

    env = dict(os.environ)
    if native_skiko:
        env["SKIKO_NATIVE_GL_ADDON"] = native_skiko

    # Configure swap interval dynamically based on mode (1 for REAL, 0 otherwise)
    swap_interval = "1" if config["modes"] == "real" else "0"
    env["SKIKO_SDL_SWAP_INTERVAL"] = swap_interval

    script_path = os.path.join(benchmarks_dir, "run_benchmarks.main.kts")

    base_args = [
        f"modes={config['modes']}",
        f"warmupCount={config['warmupCount']}",
        f"frameCount={config['frameCount']}",
        "saveStatsToJSON=true",
        f"runs=1",
        f"version={compose_version}"
    ] + config["extra_args"]

    os.makedirs(target_run_dir, exist_ok=True)
    copied_count = 0

    if config["single"]:
        # Run benchmark by benchmark in separate processes
        for b_name in benchmarks_to_run:
            clean_temporary_outputs()
            print(f"\n--- [{platform} | {suite_name}] Benchmark: {b_name} ---")
            cmd = [
                script_path,
                platform,
                f"benchmarks={b_name}",
                "separateProcess=false"
            ] + base_args

            print(f"Exec: {' '.join(cmd)}")
            res = subprocess.run(cmd, cwd=benchmarks_dir, env=env)
            if res.returncode != 0:
                print(f"[ERROR] Benchmark '{b_name}' exited with code {res.returncode}")

            # Check if json was generated in archive or json-reports
            found_file = None
            for ad in arch_dirs:
                if os.path.exists(ad):
                    for root, _, files in os.walk(ad):
                        for f in files:
                            if f.endswith(".json") and (f == f"{b_name}.json" or b_name in f):
                                found_file = os.path.join(root, f)
                                break
                        if found_file:
                            break
                if found_file:
                    break

            if not found_file and os.path.exists(reports_dir):
                for f in os.listdir(reports_dir):
                    if f.endswith(".json") and (f == f"{b_name}.json" or b_name in f):
                        found_file = os.path.join(reports_dir, f)
                        break

            if found_file:
                dest_filename = f"{b_name}.json"
                dest_path = os.path.join(target_run_dir, dest_filename)
                shutil.copy2(found_file, dest_path)
                print(f"  [SAVED] {dest_filename} -> {dest_path}")
                copied_count += 1
            else:
                print(f"  [WARN] Could not find output JSON report for benchmark '{b_name}'")

            clean_temporary_outputs()
    else:
        # Run all benchmarks together in a single execution
        clean_temporary_outputs()
        benchmarks_arg = ",".join(benchmarks_to_run)
        cmd = [
            script_path,
            platform,
            f"benchmarks={benchmarks_arg}",
            "separateProcess=false"
        ] + base_args

        print(f"Exec: {' '.join(cmd)}")
        res = subprocess.run(cmd, cwd=benchmarks_dir, env=env)
        if res.returncode != 0:
            print(f"[ERROR] Suite '{suite_name}' exited with code {res.returncode}")

        for ad in arch_dirs:
            if os.path.exists(ad):
                for root, _, files in os.walk(ad):
                    for f in files:
                        if f.endswith(".json"):
                            src_f = os.path.join(root, f)
                            dest_filename = f
                            dest_path = os.path.join(target_run_dir, dest_filename)
                            if not os.path.exists(dest_path):
                                shutil.copy2(src_f, dest_path)
                                print(f"  [SAVED] {dest_filename} -> {dest_path}")
                                copied_count += 1

        if os.path.exists(reports_dir):
            for f in os.listdir(reports_dir):
                if f.endswith(".json"):
                    src_f = os.path.join(reports_dir, f)
                    dest_filename = f
                    dest_path = os.path.join(target_run_dir, dest_filename)
                    if not os.path.exists(dest_path):
                        shutil.copy2(src_f, dest_path)
                        print(f"  [SAVED] {dest_filename} -> {dest_path}")
                        copied_count += 1

        clean_temporary_outputs()

    print(f"\n[SUMMARY] Saved {copied_count} benchmark reports into '{target_run_dir}'")
    return copied_count > 0

def main():
    platforms_list_str = ", ".join(SUPPORTED_PLATFORMS)
    suites_list_str = ", ".join(SUITE_CONFIGS.keys())
    benchmarks_list_str = ", ".join(ALL_BENCHMARKS)

    parser = argparse.ArgumentParser(
        description="Automated Benchmark Suite Runner for Compose Multiplatform",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=f"""Available Platforms:
  {platforms_list_str}

Available Suites:
  {suites_list_str}

Available Benchmarks:
  {benchmarks_list_str}
"""
    )
    parser.add_argument(
        "--platforms",
        type=str,
        default="all",
        help=f"Comma-separated platforms: {platforms_list_str} (default: all)"
    )
    parser.add_argument(
        "--suites",
        type=str,
        default="all",
        help=f"Comma-separated suites: {suites_list_str} (default: all)"
    )
    parser.add_argument(
        "--benchmarks",
        type=str,
        default=None,
        help=f"Comma-separated list of benchmarks to filter (e.g. {ALL_BENCHMARKS[0]},{ALL_BENCHMARKS[1]}). If omitted, all benchmarks are run."
    )
    parser.add_argument(
        "--runs",
        type=int,
        default=1,
        help="Number of run repetitions for each suite (default: 1)"
    )
    parser.add_argument(
        "--native-skiko",
        type=str,
        default=None,
        help="Path to native_skiko.node for wasm-sdl (auto-detected if omitted)"
    )
    parser.add_argument(
        "--output-dir",
        type=str,
        default=None,
        help="Base results directory (default: benchmarks/multiplatform/benchmarks/benchmarks_results)"
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Print planned operations without executing"
    )

    args = parser.parse_args()

    # Determine benchmarks directory
    benchmarks_dir = os.path.dirname(os.path.abspath(__file__))

    output_base_dir = args.output_dir or os.path.join(
        benchmarks_dir, "benchmarks", "benchmarks_results"
    )

    compose_version = get_compose_version(benchmarks_dir)
    native_skiko = args.native_skiko or find_native_skiko()

    # Parse platforms
    if args.platforms.strip().lower() == "all":
        platforms = list(SUPPORTED_PLATFORMS)
    else:
        raw_platforms = [p.strip().lower() for p in args.platforms.split(",") if p.strip()]
        platforms = []
        for p in raw_platforms:
            if p in ("web", "wasm_web"):
                p = "wasm-web"
            if p not in SUPPORTED_PLATFORMS:
                print(f"[ERROR] Invalid platform '{p}'. Supported: {platforms_list_str}")
                sys.exit(1)
            platforms.append(p)

    # Parse suites
    valid_suites = list(SUITE_CONFIGS.keys())
    if args.suites.strip().lower() == "all":
        suites = valid_suites
    else:
        suites = [s.strip().lower() for s in args.suites.split(",") if s.strip()]
        for s in suites:
            if s not in valid_suites:
                print(f"[ERROR] Invalid suite '{s}'. Supported: {suites_list_str}")
                sys.exit(1)

    benchmark_filter = [b.strip() for b in args.benchmarks.split(",")] if args.benchmarks else None

    print("=" * 80)
    print("COMPOSE MULTIPLATFORM AUTOMATED BENCHMARK SUITE")
    print("=" * 80)
    print(f"Benchmarks Dir  : {benchmarks_dir}")
    print(f"Output Directory: {output_base_dir}")
    print(f"Compose Version : {compose_version}")
    print(f"Native Skiko    : {native_skiko or 'Not configured'}")
    print(f"Platforms       : {', '.join(platforms)}")
    print(f"Suites          : {', '.join(suites)}")
    print(f"Runs per Suite  : {args.runs}")
    if benchmark_filter:
        print(f"Benchmark Filter: {', '.join(benchmark_filter)}")
    print("=" * 80)

    start_total_time = time.time()

    for run_num in range(1, args.runs + 1):
        if args.runs > 1:
            print(f"\n>>>>>>>>>>>> GLOBAL REPETITION {run_num}/{args.runs} <<<<<<<<<<<<")
        for plat in platforms:
            for suite in suites:
                config = SUITE_CONFIGS[suite]
                run_suite_for_platform(
                    platform=plat,
                    suite_name=suite,
                    config=config,
                    benchmarks_dir=benchmarks_dir,
                    output_base_dir=output_base_dir,
                    compose_version=compose_version,
                    native_skiko=native_skiko,
                    benchmark_filter=benchmark_filter,
                    dry_run=args.dry_run
                )

    elapsed_total = time.time() - start_total_time
    print("\n" + "=" * 80)
    print(f"ALL BENCHMARK SUITES COMPLETED in {elapsed_total:.2f}s ({elapsed_total/60.0:.2f} min)")
    print("=" * 80)

if __name__ == "__main__":
    main()
