"""Review the staged tree without printing matching text or filenames."""
from pathlib import Path
import os
import re
import subprocess
import sys
import unicodedata

def git(*args):
    return subprocess.check_output(["git", *args])

def norm(text):
    return unicodedata.normalize("NFKC", text).casefold()

def blocked(text, extra):
    rules = [
        r"(?i)[a-z]:[\\/](?:users|documents and settings)[\\/]",
        r"(?i)/(?:home|users)/[^/\s]+/",
        r"(?i)-----BEGIN [A-Z ]*PRIVATE KEY-----",
        r"(?i)\b(?:gh[pousr]_|github_pat_|sk-)[\w-]{16,}",
        r"(?i)\b(?:authorization:\s*bearer|password\s*[:=]\s*['" + '"' + r"])[\w.+/-]{6,}",
        r"(?i)\b[\w.-]+\.edu(?:\.[a-z]{2})?\b",
        r"(?i)\b(?!02:00:00:00:00:00\b)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\b",
    ]
    return any(re.search(rule, text) for rule in rules) or any(word in norm(text) for word in extra)

def main():
    os.chdir(git("rev-parse","--show-toplevel").decode().strip())
    extra=[]
    if os.getenv("LIGHTLINK_BLOCKLIST"):
        path=Path(os.environ["LIGHTLINK_BLOCKLIST"]).resolve()
        if path.is_relative_to(Path.cwd()):
            sys.exit("Keep the blocklist outside this repository.")
        extra=[norm(s.strip()) for s in path.read_text(encoding="utf-8-sig").splitlines() if s.strip()]
    allow=re.compile(r"(?:\.gitignore|LICENSE|README\.md|docs/[\w-]+\.md|tools/check_public\.py|"
                     r"android/(?:README\.md|build\.py|AndroidManifest\.xml|res/\w+/\w+\.xml|(?:src|tests)/\w+\.kt)|"
                     r"windows/(?:README\.md|build\.ps1|\w+\.cs)|\.github/workflows/check\.yml)")
    entries=git("ls-files","--stage","-z").split(b"\0")[:-1]
    for i,entry in enumerate(entries,1):
        meta,name=entry.split(b"\t",1)
        mode,oid,stage=meta.split()
        try:
            filename=name.decode("utf-8")
            if mode not in (b"100644",b"100755") or stage!=b"0" or not allow.fullmatch(filename):
                raise ValueError()
            data=git("cat-file","blob",oid.decode())
            if len(data)>262144 or b"\0" in data or blocked(filename+"\n"+data.decode("utf-8"),extra):
                raise ValueError()
        except ValueError:
            sys.exit("Blocked staged entry #"+str(i)+". Review locally using git ls-files.")
    print("Checked",len(entries),"staged source and documentation files.")
if __name__=="__main__":
    main()
