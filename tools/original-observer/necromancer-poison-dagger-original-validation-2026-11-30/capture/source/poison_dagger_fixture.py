"""Install the hash-pinned, headless-validated dagger into the owned naked fixture."""
import hashlib
import struct
from pathlib import Path

ITEM = Path(__file__).with_name('fixtures') / 'equipped-dgr-1.10f.d2i'
ITEM_SHA256 = '05c18ae6c9fa4bf432e80e73f5272965122fd1ce6dc077f114fd40e5e67f7b64'
EMPTY_TAIL = b'JM\0\0JM\0\0jfkf\0'


def equip_fixed_dagger(data, fixture):
    if data[40] != 2 or struct.unpack_from('<4I', data, 120) != (73,) * 4:
        raise ValueError('Dagger fixture requires CXNecro skill73 on both active/swapped slots')
    _, offset = fixture.read_stats(data)
    if data[offset:offset + 2] != b'if' or data[offset + 2 + 7] != 20:
        raise ValueError('Dagger fixture requires learned Poison Dagger level20')
    tail = offset + 32
    if data[tail:] != EMPTY_TAIL:
        raise ValueError('Refusing to replace a non-empty inventory')
    item = ITEM.read_bytes()
    if hashlib.sha256(item).hexdigest() != ITEM_SHA256:
        raise ValueError('Dagger record differs from the round-trip-validated fixture')
    result = bytearray(data[:tail]) + b'JM\1\0' + item + EMPTY_TAIL[4:]
    struct.pack_into('<I', result, 16, 0)  # fixed main-hand equipment set, not empty weapon swap
    struct.pack_into('<I', result, 8, len(result))
    struct.pack_into('<I', result, 12, fixture.checksum(result))
    return result, dict(code='dgr', location='equipped', body_slot='RARM',
                        durability=16, quality='normal', item_count=1,
                        item_sha256=ITEM_SHA256, generator='NecromancerPoisonDaggerEquipmentTest')
