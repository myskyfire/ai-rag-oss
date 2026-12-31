"""三端副本集合级一致性对比（replica_diff）纯函数单测。"""

from app.core.replica_diff import diff_replica_sets


def test_identical_sets_are_consistent():
    result = diff_replica_sets(["c1", "c2"], ["c2", "c1"], ["c1", "c2"])
    assert result["set_comparable"] is True
    assert result["consistent"] is True
    assert result["missing_in_es"] == []
    assert result["extra_in_es"] == []
    assert result["missing_in_vector"] == []
    assert result["extra_in_vector"] == []


def test_same_count_different_ids_detected():
    # 数量都是 2，但集合不同 —— 计数对比发现不了，集合对比必须报漂移
    result = diff_replica_sets(["c1", "c2"], ["c1", "c3"], ["c2", "c4"])
    assert result["set_comparable"] is True
    assert result["consistent"] is False
    assert result["missing_in_es"] == ["c2"]
    assert result["extra_in_es"] == ["c3"]
    assert result["missing_in_vector"] == ["c1"]
    assert result["extra_in_vector"] == ["c4"]


def test_missing_and_extra_lists_are_sorted_and_limited():
    mysql = [f"m{i:02d}" for i in range(10)]
    result = diff_replica_sets(mysql, [], [], sample_limit=3)
    assert result["consistent"] is False
    assert result["missing_in_es"] == ["m00", "m01", "m02"]
    assert result["missing_in_vector"] == ["m00", "m01", "m02"]
    assert result["extra_in_es"] == []
    assert result["extra_in_vector"] == []


def test_none_means_not_comparable_and_not_false_positive():
    result = diff_replica_sets(["c1"], None, ["c1"])
    assert result["set_comparable"] is False
    assert result["consistent"] is True
    assert result["missing_in_es"] == []
    assert result["extra_in_es"] == []


def test_ignores_empty_and_duplicate_ids():
    # 重复 id 不改变集合语义；空值忽略
    result = diff_replica_sets(["c1", "c1", ""], ["c1"], ["c1", None])  # type: ignore[list-item]
    assert result["set_comparable"] is True
    assert result["consistent"] is True


def test_extra_in_both_replicas_detected():
    result = diff_replica_sets(["c1"], ["c1", "ghost"], ["c1", "ghost"])
    assert result["consistent"] is False
    assert result["extra_in_es"] == ["ghost"]
    assert result["extra_in_vector"] == ["ghost"]
    assert result["missing_in_es"] == []
    assert result["missing_in_vector"] == []