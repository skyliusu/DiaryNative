import io, os, subprocess, shutil

ROOT = os.getcwd()
BACKUP = os.path.abspath(os.path.join(ROOT, "..", "DiaryNative_untracked_backup_20261119"))

# Ask git for untracked, non-ignored files
out = subprocess.check_output(
    ["git", "ls-files", "--others", "--exclude-standard"], cwd=ROOT
).decode("utf-8", "replace")
files = [l.strip() for l in out.splitlines() if l.strip()]

# Only move files under app/src/ (source + resources); leave local.properties, .bat, scripts alone
targets = [f for f in files if f.replace("\\", "/").startswith("app/src/")]

moved = 0
for rel in targets:
    src = os.path.join(ROOT, rel)
    dst = os.path.join(BACKUP, rel)
    if not os.path.isfile(src):
        continue
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.move(src, dst)
    moved += 1

print("MOVED=%d" % moved)
print("BACKUP=%s" % BACKUP)
with io.open(os.path.join(ROOT, ".moved_manifest.txt"), "w", encoding="utf-8") as f:
    for rel in targets:
        f.write(rel + "\n")
