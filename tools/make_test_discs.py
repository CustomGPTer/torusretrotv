#!/usr/bin/env python3
"""Makes the small original disc and cartridge files the scanner tests use (no real game data)."""
import io, os, struct, sys, zipfile, zlib
import pycdlib

def iso(system_id, files):
    p = pycdlib.PyCdlib(); p.new(sys_ident=system_id, interchange_level=3)
    for path, data in files.items():
        parts = path.split('/')
        for i in range(1, len(parts)):
            d = '/' + '/'.join(parts[:i])
            try: p.add_directory(d)
            except Exception: pass
        p.add_fp(io.BytesIO(data), len(data), '/' + path + ';1')
    out = io.BytesIO(); p.write_fp(out); p.close()
    return out.getvalue()

def raw2352(data):
    out = bytearray()
    for i in range(0, len(data), 2048):
        sec = data[i:i + 2048].ljust(2048, b'\0')
        out += b'\x00' + b'\xff' * 10 + b'\x00' + b'\x00\x02\x00' + b'\x02' + b'\0' * 8 + sec + b'\0' * 280
    return bytes(out)

def cso(data, block=2048):
    blocks = (len(data) + block - 1) // block
    header = struct.pack('<4sIQIBB2x', b'CISO', 24, len(data), block, 1, 0)
    index_size = (blocks + 1) * 4
    pos = 24 + index_size
    index, body = [], bytearray()
    for b in range(blocks):
        chunk = data[b * block:(b + 1) * block].ljust(block, b'\0')
        c = zlib.compressobj(9, zlib.DEFLATED, -15); z = c.compress(chunk) + c.flush()
        index.append(pos + len(body)); body += z
    index.append(pos + len(body))
    return header + struct.pack('<%dI' % len(index), *index) + bytes(body)

def sfo(pairs):
    keys = b''; data = b''; entries = b''
    for k, v in pairs.items():
        vb = v.encode() + b'\0'; vlen = len(vb); pad = (vlen + 3) // 4 * 4
        entries += struct.pack('<HHIII', len(keys), 0x0204, vlen, pad, len(data))
        keys += k.encode() + b'\0'; data += vb.ljust(pad, b'\0')
    keys = keys.ljust((len(keys) + 3) // 4 * 4, b'\0')
    kstart = 20 + len(entries); dstart = kstart + len(keys)
    return struct.pack('<4sIIII', b'\0PSF', 0x101, kstart, dstart, len(pairs)) + entries + keys + data

out = sys.argv[1]
w = lambda name, b: open(os.path.join(out, name), 'wb').write(b)
ps1 = iso('PLAYSTATION', {'SYSTEM.CNF': b'BOOT = cdrom:\\SLUS_000.67;1\r\nTCB = 4\r\n', 'SLUS_000.67': b'\0' * 4096})
w('Night Castle.iso', ps1)
w('Night Castle Raw.bin', raw2352(ps1))
w('Night Castle Raw.cue', b'FILE "Night Castle Raw.bin" BINARY\r\n  TRACK 01 MODE2/2352\r\n    INDEX 01 00:00:00\r\n')
psp = iso('PSP GAME', {'PSP_GAME/PARAM.SFO': sfo({'CATEGORY': 'UG', 'DISC_ID': 'ULES00151', 'TITLE': 'Test'}), 'UMD_DATA.BIN': b'ULES-00151|0001'})
w('Pocket City.iso', psp)
w('Pocket City.cso', cso(psp))
for n in (1, 2):
    w(f'Long Story (Europe) (Disc {n}).iso', iso('PLAYSTATION', {'SYSTEM.CNF': b'BOOT = cdrom:\\SLES_123.4%d;1\r\n' % n}))
w('mystery.iso', iso('', {'README.TXT': b'hello'}))
md = bytearray(512 * 1024); md[0x100:0x110] = b'SEGA MEGA DRIVE '
w('Sonic The Hedgehog 2 (World).bin', bytes(md))
z = io.BytesIO()
with zipfile.ZipFile(z, 'w') as zf: zf.writestr('Super Mario Bros. 3 (USA).nes', b'NES\x1a' + b'\0' * 40000)
w('smb3.zip', z.getvalue())
w('scph5501.bin', b'\x13' * 1024)
print('test discs written')
