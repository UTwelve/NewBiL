"""Keep just the public fields used by the TV calendar. No user-specific data."""
import json
import math
import re
import sys
import time
import urllib.request
from pathlib import Path
from urllib.parse import urlsplit

SOURCE = 'https://api.bgm.tv/calendar'
USER_AGENT = 'UTwelve/NewBiL-Calendar/1.0 (https://github.com/UTwelve/NewBiL)'


def compact(data, updated):
    days = []
    seen = set()
    for bucket in data:
        day = bucket['weekday']['id']
        items = []
        for item in bucket['items']:
            key = item['id']
            name = (item.get('name_cn') or '').strip() or item['name'].strip()
            if type(key) is not int or key <= 0 or key in seen or not name:
                continue
            seen.add(key)
            row = {'id': key, 'name': name[:256]}
            rating = (item.get('rating') or {}).get('score')
            if isinstance(rating, (int, float)) and math.isfinite(rating) and 0 < rating <= 10:
                row['rating'] = {'score': rating}
            images = item.get('images') or {}
            for size in ('common', 'medium', 'large', 'small'):
                url = urlsplit(images.get(size) or '')
                if url.hostname == 'lain.bgm.tv' and re.fullmatch(r'/(r/\d+/)?pic/cover/[\w./-]+', url.path) and '..' not in url.path:
                    row['images'] = {'common': 'https://lain.bgm.tv' + url.path}
                    break
            items.append(row)
        days.append({'weekday': {'id': day}, 'items': items})
    if sorted(d['weekday']['id'] for d in days) != list(range(1, 8)) or not seen:
        raise ValueError('Missing or empty week')
    return {'updated': updated, 'days': days}


if __name__ == '__main__':
    if len(sys.argv) == 3:
        source = Path(sys.argv[2])
        raw, timestamp = source.read_bytes(), source.stat().st_mtime
    else:
        request = urllib.request.Request(SOURCE, headers={'User-Agent': USER_AGENT})
        with urllib.request.urlopen(request, timeout=20) as response:
            raw, timestamp = response.read(4 * 1024 * 1024), time.time()
    data = compact(json.loads(raw), int(timestamp * 1000))
    payload = json.dumps(data, ensure_ascii=False, separators=(',', ':')).encode('utf-8')
    if len(payload) > 512 * 1024:
        raise ValueError('Snapshot too large')
    target = Path(sys.argv[1])
    target.parent.mkdir(exist_ok=True, parents=True)
    target.write_bytes(payload)
    print('Bangumi:', len(data['days']), 'days,', sum(len(d['items']) for d in data['days']), 'titles')
