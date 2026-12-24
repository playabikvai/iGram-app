#!/usr/bin/env python3
"""Convert Phosphor icons (MIT, https://phosphoricons.com) to Android VectorDrawables for iGram.
usage: phosphor2vd.py <weight> <out_dir> name=icon-name [name=icon-name ...]
Icons are fetched from github.com/phosphor-icons/core (assets/<weight>/<icon>.svg)."""
import re, sys, urllib.request, os
weight, out = sys.argv[1], sys.argv[2]
for pair in sys.argv[3:]:
    name, icon = pair.split('=')
    suffix = '' if weight == 'regular' else '-' + weight
    url = f"https://raw.githubusercontent.com/phosphor-icons/core/main/assets/{weight}/{icon}{suffix}.svg"
    svg = urllib.request.urlopen(url).read().decode()
    paths = re.findall(r'<path[^>]*\sd="([^"]+)"', svg)
    if not paths:
        raise SystemExit('no path in ' + icon)
    body = ''.join(f'    <path android:fillColor="#FFFFFFFF" android:pathData="{d}"/>\n' for d in paths)
    xml = ('<?xml version="1.0" encoding="utf-8"?>\n'
           f'<!-- Phosphor icon "{icon}" ({weight}), MIT License, Copyright (c) 2023 Phosphor Icons -->\n'
           '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
           '    android:width="24dp" android:height="24dp"\n'
           '    android:viewportWidth="256" android:viewportHeight="256">\n' + body + '</vector>\n')
    open(os.path.join(out, name + '.xml'), 'w').write(xml)
    print('wrote', name)
