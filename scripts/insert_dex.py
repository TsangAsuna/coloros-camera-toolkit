import sys
import zipfile

src_apk, dex_path, dst_apk = sys.argv[1], sys.argv[2], sys.argv[3]

with zipfile.ZipFile(src_apk, "r") as zin:
    with zipfile.ZipFile(dst_apk, "w") as zout:
        for item in zin.infolist():
            if item.filename == "classes.dex":
                continue
            data = zin.read(item.filename)
            zout.writestr(item, data)
        with open(dex_path, "rb") as f:
            zout.writestr("classes.dex", f.read(), compress_type=zipfile.ZIP_DEFLATED)

print("inserted classes.dex ->", dst_apk)
