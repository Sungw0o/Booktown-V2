"""운영 코드의 원문 정리·10부 분할·조각 분할을 옮긴 함수와 비교용 분할 방식."""
import random
import re
import urllib.request
from pathlib import Path

BOOKS = {"11": "Alice's Adventures in Wonderland", "43": "Dr. Jekyll and Mr. Hyde", "35": "The Time Machine"}
HEADING = re.compile(r"(?i)^(chapter|letter|book|part)\s+[ivxlcdm\d]+(?:[.:\s-].*)?$")
CONTENT_START = re.compile(
    r"^(Chapter\s+\d+.*|CHAPTER\s+[IVX\d]+.*|Letter\s+\d+.*|LETTER\s+[IVX\d]+.*|\d+\.\s+.+)$"
    r"|(?i:^(Preface|Prologue)\b.*|^(Book|Part)\s+[IVX\d]+.*)"
)
SENTENCE_END = re.compile(r"(?<=[.!?])[\"'”’)\]_]*\s+")


def load_raw(book_id: str, cache: Path) -> str:
    path = cache / f"pg{book_id}.txt"
    if not path.exists():
        cache.mkdir(parents=True, exist_ok=True)
        partial = path.with_suffix(".part")  # 중간에 끊긴 파일이 캐시로 남지 않게 한다
        urllib.request.urlretrieve(f"https://www.gutenberg.org/cache/epub/{book_id}/pg{book_id}.txt", partial)
        partial.replace(path)
    return path.read_text(encoding="utf-8-sig")


def clean(raw: str) -> str:
    """ContentProcessor.stripProjectGutenbergBoilerplate + removeFrontAndBackMatter."""
    text = raw.replace("\r\n", "\n")
    start = text.index("\n", text.index("*** START OF")) + 1
    lines = text[start:text.index("*** END OF")].strip().split("\n")
    first = next((i for i, line in enumerate(lines[:242]) if CONTENT_START.match(line.strip())), 0)
    return "\n".join(line.rstrip() for line in lines[first:]
                     if line.strip().upper() not in ("CONTENTS", "TABLE OF CONTENTS")
                     and not line.strip().upper().startswith("PRODUCED BY ")).strip()


def chapters(text: str) -> list[str]:
    """ContentChapterSegmenter.createSegments. 문단이 아주 긴 책의 문장 분할은 대상 책에 없어 막아 둔다."""
    text = re.sub(r"\n{3,}", "\n\n", re.sub(r"[\t ]+", " ", text)).strip()
    paragraphs = [p.strip() for p in re.split(r"\n\s*\n", text) if p.strip()]
    units, i = [], 0
    while i < len(paragraphs):
        unit = paragraphs[i]
        if HEADING.match(re.sub(r"\s+", " ", unit)) and i + 1 < len(paragraphs):
            i += 1
            unit += "\n\n" + paragraphs[i]
        assert len(unit) <= len(text) // 10 * 3 // 2, "문장 분할이 필요한 책은 지원하지 않음"
        units.append(unit)
        i += 1
    groups, pos, remaining = [], 0, sum(map(len, units))
    for g in range(10):
        left, group, size = 10 - g, [], 0
        target = max(1, remaining // left)
        while pos < len(units) - (left - 1) and not (group and size >= target):
            group.append(units[pos])
            size += len(units[pos])
            pos += 1
        groups.append("\n\n".join(group).strip())
        remaining -= size
    return groups


def fixed(size: int, overlap: int):
    """RagService.chunkText와 같은 고정 길이 분할."""
    return lambda text: [text[s:s + size] for s in range(0, len(text), size - overlap)]


def boundary(size: int):
    """문단을 size 이하로 모으고, 한 문단이 넘치면 문장 끝에서 자른다. 겹침은 없다."""
    def split(text: str) -> list[str]:
        pieces = []
        for paragraph in text.split("\n\n"):
            if len(paragraph) <= size:
                pieces.append(("\n\n", paragraph))
                continue
            for n, sentence in enumerate(SENTENCE_END.sub(lambda m: m.group() + "\0", paragraph).split("\0")):
                for k in range(0, len(sentence), size):
                    pieces.append(("" if n or k else "\n\n", sentence[k:k + size]))
        chunks = []
        for sep, piece in pieces:
            if chunks and len(chunks[-1]) + len(sep) + len(piece) <= size:
                chunks[-1] += sep + piece
            else:
                chunks.append(piece)
        return chunks
    return split


def sample_passages(book_text: str, seed: str, slots: int = 20) -> list[str]:
    """본문을 같은 길이의 칸으로 나누고, 칸마다 난수 위치 다음 문장부터 150자 이상을 뽑는다."""
    rng, width, picked = random.Random(seed), len(book_text) // slots, []
    for slot in range(slots):
        position = slot * width + rng.randrange(int(width * 0.8))
        start = SENTENCE_END.search(book_text, position).end()
        end = start
        while end - start < 150:
            match = SENTENCE_END.search(book_text, end)
            end = match.end() if match else len(book_text)
            if not match:
                break
        picked.append(re.sub(r"\s+", " ", book_text[start:end]).strip())
    return picked


if __name__ == "__main__":  # 정답 후보 출력
    import sys
    for book in BOOKS:
        body = "\n\n".join(chapters(clean(load_raw(book, Path(sys.argv[1])))))
        for n, passage in enumerate(sample_passages(body, f"booktown-{book}")):
            print(f"[{book}-{n + 1:02}] {passage}")
