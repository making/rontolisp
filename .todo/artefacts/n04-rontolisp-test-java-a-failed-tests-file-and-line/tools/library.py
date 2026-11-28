# library.py CASE_JSON JAR: the case's library as the sources jar on its source path.
import json
import sys
import zipfile

case = json.load(open(sys.argv[1], encoding="utf-8"))
library = case.get("library")
if library:
    with zipfile.ZipFile(sys.argv[2], "w") as jar:
        for path, text in library.items():
            jar.writestr(path, text.encode("utf-8"))
