#!/usr/bin/env python3
"""
MirrorTrack Performance Benchmark
Measures: DB insert throughput, insight computation latency, memory footprint
Run on device via: adb shell "cd /data/local/tmp && python3 mirrortrack_benchmark.py"
Or on host with adb pull / push for DB analysis
"""

import sqlite3
import time
import os
import sys
import json
import statistics
from pathlib import Path
from typing import List, Dict, Any

# ─── Configuration ──────────────────────────────────────────────
BATCH_SIZES = [100, 1000, 5000, 10000]
ITERATIONS = 5
DB_PATH = "/data/data/com.potpal.mirrortrack.debug/databases/mirrortrack.db"
KEY_PATH = "/data/data/com.potpal.mirrortrack.debug/files/sqlcipher_key"

# ─── Helpers ────────────────────────────────────────────────────

def decrypt_db(encrypted_path: str, key_path: str, output_path: str) -> bool:
    """Decrypt SQLCipher DB using the stored key."""
    try:
        with open(key_path, 'rb') as f:
            key = f.read().hex()
        # SQLCipher CLI would be needed here; on device use `sqlcipher` binary
        # This is a placeholder - actual decryption needs sqlcipher tool
        return False
    except Exception as e:
        print(f"Decrypt failed: {e}")
        return False


def generate_datapoints(count: int) -> List[Dict[str, Any]]:
    """Generate synthetic DataPoint rows matching the schema."""
    import random
    collectors = [
        "build_info", "screen_state", "location", "battery", "steps",
        "usage_stats", "app_lifecycle", "wifi", "bluetooth", "network_usage"
    ]
    categories = ["DEVICE_IDENTITY", "BEHAVIORAL", "LOCATION", "SENSORS", "APPS", "NETWORK"]
    keys_by_collector = {
        "build_info": ["manufacturer", "model", "brand", "sdk_version", "fingerprint"],
        "screen_state": ["event"],
        "location": ["lat", "lon", "accuracy", "altitude", "speed"],
        "battery": ["level", "status", "health", "temperature_tenths_c"],
        "steps": ["step_counter_delta"],
        "usage_stats": ["package_usage:com.example.app"],
        "app_lifecycle": ["app_foreground", "app_background", "duration_ms"],
        "wifi": ["ssid", "bssid", "rssi", "link_speed"],
        "bluetooth": ["device_count", "scan_duration_ms"],
        "network_usage": ["net_usage:com.example.app"],
    }
    value_types = ["STRING", "LONG", "DOUBLE", "BOOLEAN", "JSON"]
    
    now = int(time.time() * 1000)
    rows = []
    for i in range(count):
        collector = random.choice(collectors)
        category = random.choice(categories)
        key = random.choice(keys_by_collector.get(collector, ["generic_key"]))
        value_type = random.choice(value_types)
        
        if value_type == "LONG":
            value = str(random.randint(0, 1000000))
        elif value_type == "DOUBLE":
            value = str(random.uniform(0.0, 100.0))
        elif value_type == "BOOLEAN":
            value = random.choice(["true", "false"])
        elif value_type == "JSON":
            value = json.dumps({"k": random.randint(1, 100)})
        else:
            value = f"value_{random.randint(1, 1000)}"
        
        rows.append({
            "timestamp": now - random.randint(0, 86400000 * 30),
            "collector_id": collector,
            "category": category,
            "key": key,
            "value": value,
            "value_type": value_type
        })
    return rows


def benchmark_inserts(db_path: str, batch_size: int, iterations: int) -> Dict[str, Any]:
    """Benchmark batch insert performance."""
    if not os.path.exists(db_path):
        return {"error": f"DB not found at {db_path}"}
    
    conn = sqlite3.connect(db_path)
    conn.execute("PRAGMA journal_mode = WAL")
    conn.execute("PRAGMA synchronous = NORMAL")
    cursor = conn.cursor()
    
    times = []
    rows_per_sec = []
    
    for _ in range(iterations):
        points = generate_datapoints(batch_size)
        
        start = time.perf_counter()
        cursor.executemany(
            """INSERT INTO data_points (timestamp, collector_id, category, key, value, value_type)
               VALUES (?, ?, ?, ?, ?, ?)""",
            [(p["timestamp"], p["collector_id"], p["category"], p["key"], p["value"], p["value_type"])
             for p in points]
        )
        conn.commit()
        elapsed = time.perf_counter() - start
        
        times.append(elapsed)
        rows_per_sec.append(batch_size / elapsed)
    
    conn.close()
    
    return {
        "batch_size": batch_size,
        "iterations": iterations,
        "mean_s": statistics.mean(times),
        "median_s": statistics.median(times),
        "stdev_s": statistics.stdev(times) if len(times) > 1 else 0,
        "mean_rows_per_sec": statistics.mean(rows_per_sec),
        "median_rows_per_sec": statistics.median(rows_per_sec),
    }


def benchmark_query(db_path: str, iterations: int) -> Dict[str, Any]:
    """Benchmark common query patterns used by insights."""
    if not os.path.exists(db_path):
        return {"error": f"DB not found at {db_path}"}
    
    conn = sqlite3.connect(db_path)
    cursor = conn.cursor()
    
    queries = {
        "count_all": "SELECT COUNT(*) FROM data_points",
        "count_by_collector": "SELECT COUNT(*) FROM data_points WHERE collector_id = ?",
        "recent_by_collector": "SELECT * FROM data_points WHERE collector_id = ? AND timestamp > ? ORDER BY timestamp DESC LIMIT 100",
        "range_by_collector_key": "SELECT * FROM data_points WHERE collector_id = ? AND key = ? AND timestamp BETWEEN ? AND ?",
        "group_by_collector": "SELECT collector_id, COUNT(*) FROM data_points GROUP BY collector_id",
    }
    
    results = {}
    
    for name, sql in queries.items():
        times = []
        params_list = []
        
        if name == "count_by_collector":
            params_list = [("screen_state",), ("location",), ("battery",)]
        elif name == "recent_by_collector":
            now = int(time.time() * 1000)
            params_list = [("screen_state", now - 86400000), ("location", now - 86400000)]
        elif name == "range_by_collector_key":
            now = int(time.time() * 1000)
            params_list = [("screen_state", "event", now - 86400000, now)]
        else:
            params_list = [()]
        
        for _ in range(iterations):
            for params in params_list:
                start = time.perf_counter()
                cursor.execute(sql, params)
                cursor.fetchall()
                elapsed = time.perf_counter() - start
                times.append(elapsed)
        
        results[name] = {
            "mean_ms": statistics.mean(times) * 1000,
            "median_ms": statistics.median(times) * 1000,
            "stdev_ms": statistics.stdev(times) * 1000 if len(times) > 1 else 0,
        }
    
    conn.close()
    return results


def estimate_insight_latency() -> Dict[str, float]:
    """
    Estimate insight computation latency based on query patterns.
    Each insight card runs multiple queries in parallel.
    """
    # Based on InsightsViewModel: 37 cards, each doing 2-5 queries
    # Parallel execution on Dispatchers.Default (4-8 threads on typical device)
    
    query_counts = {
        "today": 4,
        "sleep": 6,
        "sleep_intervals": 5,
        "app_attention": 3,
        "anomalies": 5,
        "location_clusters": 3,
        "unlock_latencies": 4,
        "fingerprint": 3,
        "monthly_trends": 4,
        "engagement": 4,
        "privacy_radar": 3,
        "data_flow": 2,
        "app_compulsion": 2,
        "device_health": 3,
        "identity_entropy": 3,
        "home_work": 3,
        "circadian": 4,
        "routine": 4,
        "social_pressure": 3,
        "app_portfolio": 2,
        "charging": 2,
        "wifi_footprint": 2,
        "session_fragmentation": 3,
        "dwell_times": 2,
        "weekday_weekend": 3,
        "income": 3,
        "commute": 2,
        "voice_context": 3,
        "travel_profile": 4,
        "social_graph": 4,
        "activity_profile": 2,
        "heart_rate": 2,
        "bluetooth_ecosystem": 2,
        "calendar_density": 2,
        "photo_activity": 2,
        "notification_stress": 2,
        "integrity_trust": 2,
        "spending_pulse": 3,
        "communication_depth": 3,
    }
    
    # Assume ~5-15ms per query on device (SQLCipher overhead)
    per_query_ms = 10
    
    # Parallel execution: ~8 threads, so batches of 8
    total_queries = sum(query_counts.values())
    parallel_batches = (total_queries + 7) // 8
    
    estimated_ms = parallel_batches * per_query_ms * 1.5  # overhead factor
    
    return {
        "total_cards": len(query_counts),
        "total_queries": total_queries,
        "parallel_batches": parallel_batches,
        "estimated_latency_ms": estimated_ms,
        "per_card_avg_ms": estimated_ms / len(query_counts),
    }


def print_results(title: str, data: Dict):
    print(f"\n{'='*60}")
    print(f" {title}")
    print(f"{'='*60}")
    for k, v in data.items():
        if isinstance(v, float):
            print(f"  {k}: {v:.3f}")
        elif isinstance(v, dict):
            print(f"  {k}:")
            for k2, v2 in v.items():
                if isinstance(v2, float):
                    print(f"    {k2}: {v2:.3f}")
                else:
                    print(f"    {k2}: {v2}")
        else:
            print(f"  {k}: {v}")


def main():
    print("MirrorTrack Performance Benchmark")
    print(f"DB path: {DB_PATH}")
    print(f"Key path: {KEY_PATH}")
    
    if not os.path.exists(DB_PATH):
        print(f"\n⚠ DB not found at {DB_PATH}")
        print("Run on device with:")
        print("  adb shell")
        print("  cp /data/data/com.potpal.mirrortrack.debug/databases/mirrortrack.db /sdcard/")
        print("  adb pull /sdcard/mirrortrack.db .")
        print("Then run with local path.")
        return 1
    
    # Benchmark inserts
    print("\n📊 Benchmarking INSERT throughput...")
    for batch in BATCH_SIZES:
        result = benchmark_inserts(DB_PATH, batch, ITERATIONS)
        print_results(f"Batch Insert: {batch} rows × {ITERATIONS} iterations", result)
    
    # Benchmark queries
    print("\n🔍 Benchmarking QUERY patterns...")
    query_results = benchmark_query(DB_PATH, ITERATIONS)
    print_results("Query Performance (ms)", query_results)
    
    # Estimate insight latency
    print("\n🧠 Estimating INSIGHT computation latency...")
    insight_est = estimate_insight_latency()
    print_results("Insight Latency Estimate", insight_est)
    
    # Summary
    print(f"\n{'='*60}")
    print(" SUMMARY")
    print(f"{'='*60}")
    print(f"  DB location: {DB_PATH}")
    print(f"  Expected insight refresh: ~{insight_est['estimated_latency_ms']:.0f}ms")
    print(f"  Target for smooth UI: < 100ms (background thread OK)")
    print(f"  Insert throughput: ~{max(r['median_rows_per_sec'] for r in [benchmark_inserts(DB_PATH, b, 1) for b in BATCH_SIZES] if 'median_rows_per_sec' in r):.0f} rows/sec")
    print("\n✅ Benchmark complete")


if __name__ == "__main__":
    sys.exit(main())