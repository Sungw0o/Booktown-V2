# /// script
# requires-python = ">=3.10"
# dependencies = ["numpy", "onnxruntime", "tokenizers<1", "huggingface_hub"]
# ///
"""분할 방식별 검색 품질 비교. 실행: uv run scripts/rag-eval/evaluate.py [--model small|base|openai]

검색은 책 안에서 코사인 유사도를 전부 계산한다(ChromaDB의 근사 검색 오차를 빼고 분할 방식만 비교).
openai는 유료이며 OPENAI_API_KEY가 필요하다.
"""
import argparse
import json
import math
import os
import re
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np

from corpus import BOOKS, boundary, chapters, clean, fixed, load_raw

HERE, TOP_K = Path(__file__).parent, 5
SERVICE_QUERY = "이 작품의 핵심 줄거리, 주요 인물, 주제 의식"  # SummaryProcessor가 쓰는 유일한 검색어
METHODS = {
    "현재: 1000자, 겹침 100": fixed(1000, 100),
    "비교: 1000자, 겹침 없음": fixed(1000, 0),
    "후보: 1000자, 겹침 200": fixed(1000, 200),
    "후보: 문단·문장 경계": boundary(1000),
}


def local_embedder(name: str):
    import onnxruntime
    from huggingface_hub import hf_hub_download
    from tokenizers import Tokenizer
    repo = f"Xenova/multilingual-e5-{name}"
    tokenizer = Tokenizer.from_file(hf_hub_download(repo, "tokenizer.json"))
    tokenizer.enable_truncation(512)
    tokenizer.no_padding()
    options = onnxruntime.SessionOptions()
    options.intra_op_num_threads = 1
    session = onnxruntime.InferenceSession(hf_hub_download(repo, "onnx/model_quantized.onnx"), options)
    inputs = {i.name for i in session.get_inputs()}

    def embed(texts: list[str], kind: str) -> np.ndarray:
        def one(text: str) -> np.ndarray:  # 배치 패딩이 양자화 결과에 주는 영향을 없애려고 한 건씩 처리
            encoded = tokenizer.encode(f"{kind}: {text}")
            ids = np.array([encoded.ids])
            feed = {"input_ids": ids, "attention_mask": np.ones_like(ids), "token_type_ids": np.zeros_like(ids)}
            vector = session.run(None, {k: v for k, v in feed.items() if k in inputs})[0][0].mean(axis=0)
            return vector / np.linalg.norm(vector)
        with ThreadPoolExecutor(5) as pool:
            return np.array(list(pool.map(one, texts)))
    return embed


def openai_embed(texts: list[str], _kind: str) -> np.ndarray:
    rows = []
    for i in range(0, len(texts), 100):
        request = urllib.request.Request(
            "https://api.openai.com/v1/embeddings",
            json.dumps({"model": "text-embedding-3-small", "input": texts[i:i + 100]}).encode(),
            {"Authorization": f"Bearer {os.environ['OPENAI_API_KEY']}", "Content-Type": "application/json"})
        with urllib.request.urlopen(request, timeout=60) as response:
            rows += [d["embedding"] for d in json.load(response)["data"]]
    return np.array(rows)


def flat(text: str) -> str:
    return re.sub(r"\s+", " ", text)


def rank_of(chunks: list[str], needles: list[str]) -> int:
    """needles 중 하나를 통째로 담은 첫 조각의 순위. 없으면 0."""
    return next((r for r, c in enumerate(chunks, 1) if any(n in c for n in needles)), 0)


def sign_test(wins: int, losses: int) -> float:
    n = wins + losses
    return min(1.0, 2 * sum(math.comb(n, k) for k in range(min(wins, losses) + 1)) / 2 ** n) if n else 1.0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", choices=["small", "base", "openai"], default="small")
    parser.add_argument("--cache", type=Path, default=HERE / ".cache")
    args = parser.parse_args()
    embed = openai_embed if args.model == "openai" else local_embedder(args.model)

    questions = json.loads((HERE / "questions.json").read_text(encoding="utf-8"))
    parts = {b: chapters(clean(load_raw(b, args.cache))) for b in BOOKS}
    for q in questions:
        assert sum(flat(p).count(q["answer"]) for p in parts[q["book"]]) == 1, f"정답 구간 확인 필요: {q['id']}"
    vectors = embed([q["question"] for q in questions] + [SERVICE_QUERY], "query")

    results = {}
    for name, split in METHODS.items():
        full, half, intact, context, coverage, size, lengths = [], [], [], [], {}, 0, []
        for book in BOOKS:
            chunks = [(n, c) for n, part in enumerate(parts[book], 1) for c in split(part)]
            matrix = embed([c for _, c in chunks], "passage")  # 운영처럼 줄바꿈을 남긴 원문 조각을 임베딩
            size += len(chunks)
            lengths += (len(c) for _, c in chunks)
            texts = [flat(c) for _, c in chunks]  # 정답 판정에만 공백을 정리
            for q, vector in zip(questions, vectors):
                if q["book"] != book:
                    continue
                order = np.argsort(-(matrix @ vector), kind="stable")
                top, gold = [texts[i] for i in order[:TOP_K]], q["answer"]
                full.append(rank_of(top, [gold]))
                half.append(rank_of(top, [gold[:len(gold) // 2], gold[len(gold) // 2:]]))
                intact.append(any(gold in t for t in texts))
                context.append(sum(map(len, top)))
            service = np.argsort(-(matrix @ vectors[-1]), kind="stable")[:TOP_K]
            coverage[BOOKS[book]] = sorted({chunks[i][0] for i in service})
        results[name] = dict(
            chunks=size, mean_chunk_chars=round(np.mean(lengths)), mean_context_chars=round(np.mean(context)),
            answer_intact=sum(intact), hit5=sum(r > 0 for r in full),
            mrr5=round(float(np.mean([1 / r if r else 0 for r in full])), 3),
            half_hit5=sum(r > 0 for r in half), ranks=full, service_query_parts=coverage)

    base = next(iter(results.values()))
    print(f"모델 {args.model}, 질문 {len(questions)}개, top {TOP_K}")
    for name, r in results.items():
        wins = sum(a > 0 and b == 0 for a, b in zip(r["ranks"], base["ranks"]))
        losses = sum(a == 0 and b > 0 for a, b in zip(r["ranks"], base["ranks"]))
        r["vs_current"] = dict(wins=wins, losses=losses, p=round(sign_test(wins, losses), 3))
        print(f"{name}: 조각 {r['chunks']}, 문맥 {r['mean_context_chars']}자, 안 잘린 정답 {r['answer_intact']}, "
              f"Hit@5 {r['hit5']}/{len(questions)} ({r['hit5'] / len(questions):.1%}), MRR@5 {r['mrr5']}, "
              f"절반 이상 Hit@5 {r['half_hit5']}, 현재 대비 +{wins}/-{losses} p={r['vs_current']['p']}")
    print("같은 책을 다시 색인해 중복이 생긴 경우(현재 방식):")
    for copies in (1, 2, 3, 5):
        kept = math.ceil(TOP_K / copies)
        hits = sum(0 < r <= kept for r in base["ranks"])
        print(f"  {copies}번 색인: top 5의 서로 다른 조각 {kept}개, Hit@5 {hits}/{len(questions)}")
    for book, covered in base["service_query_parts"].items():
        print(f"서비스 검색어의 top 5가 나온 부({book}): {covered} / 10부")
    out = HERE / "results" / f"{args.model}.json"
    out.parent.mkdir(exist_ok=True)
    out.write_text(json.dumps(results, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    # 분할 함수 자체 점검
    assert fixed(1000, 100)("a" * 1900) == ["a" * 1000, "a" * 1000, "a" * 100]
    sample = "One two. " * 300 + "\n\nShort one."
    assert flat("".join(boundary(1000)(sample))).replace(" ", "") == flat(sample).replace(" ", "")
    assert max(map(len, boundary(1000)(sample))) <= 1000
    main()
