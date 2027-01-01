importScripts("vm/libv86.js");
const encode = new TextEncoder(),
  decode = new TextDecoder();
let terminalFolder = null,
  currentRun = null;
let machine,
  buffer = "",
  job = 0,
  pending,
  reading = false;
function fail(e) {
  postMessage({ error: String(e.message || e) });
}
self.onunhandledrejection = (e) => fail(e.reason);
function send(line) {
  machine.serial0_send(line + "\n");
}
async function mountPython() {
  const blob = new Uint8Array(
    await (await fetch("vm/python.cpio")).arrayBuffer(),
  );
  const fs = machine.fs9p,
    dirs = new Map([["", 0]]);
  // Only the build-time Python image is decoded here, never project content.
  for (let offset = 0; offset + 110 <= blob.length; ) {
    const header = decode.decode(blob.subarray(offset, offset + 110));
    if (!header.startsWith("070701")) throw Error("Повреждён образ Python");
    const field = (i) => parseInt(header.slice(6 + i * 8, 14 + i * 8), 16);
    const mode = field(1),
      size = field(6),
      length = field(11);
    const name = decode.decode(
      blob.subarray(offset + 110, offset + 109 + length),
    );
    if (name === "TRAILER!!!") break;
    offset = (offset + 110 + length + 3) & ~3;
    const body = blob.subarray(offset, offset + size);
    offset = (offset + size + 3) & ~3;
    const parts = name.split("/"),
      leaf = parts.pop(),
      parent = dirs.get(parts.join("/"));
    if ((mode & 61440) === 16384)
      dirs.set(name, fs.CreateDirectory(leaf, parent));
    else if ((mode & 61440) === 40960)
      fs.CreateSymlink(leaf, parent, decode.decode(body));
    else {
      const id = await fs.CreateBinaryFile(leaf, parent, body);
      fs.inodes[id].mode = mode;
    }
  }
}
function boot() {
  machine = new V86({
    wasm_path: "vm/v86.wasm",
    bios: { url: "vm/seabios.bin" },
    vga_bios: { url: "vm/vgabios.bin" },
    bzimage: { url: "vm/linux.bin" },
    memory_size: 320 << 20,
    cmdline: "console=ttyS0,115200 tsc=reliable random.trust_cpu=on",
    filesystem: {},
    autostart: false,
    disable_speaker: true,
    disable_keyboard: true,
    disable_mouse: true,
  });
  machine.add_listener("emulator-ready", async () => {
    await mountPython();
    machine.run();
  });
  machine.add_listener("serial0-output-byte", (byte) => {
    if (byte === 13) return;
    buffer += String.fromCharCode(byte);
    if (!job && buffer.endsWith("~% ")) {
      job = 1;
      send(
        'stty -echo; export PS1="" TERM=dumb; ln -sf /mnt/bin/bash /bin/bash; ln -sf /mnt/lib/ld-musl-i386.so.1 /lib/ld-musl-i386.so.1; echo SLATE_""READY',
      );
    }
    if (byte !== 10 && buffer.length < 8192) return;
    const s = decode.decode(Uint8Array.from(buffer, (c) => c.charCodeAt(0)));
    buffer = "";
    if (!reading && s.trim() === "SLATE_READY") {
      postMessage({ ready: true });
      return;
    }
    if (!pending) return;
    if (!reading && s.trim() === pending) {
      reading = true;
      return;
    }
    if (reading && s.startsWith(pending + ":")) {
      reading = false;
      pending = null;
      const code = Number(s.split(":")[1]),
        run = currentRun;
      currentRun = null;
      (async () => {
        const files = run?.manual ? await snapshot(run.folder) : null;
        postMessage({ exit: code, files });
      })().catch(() => postMessage({ exit: code, files: null }));
      return;
    }
    if (reading) postMessage({ output: s });
  });
}

async function snapshot(folder) {
  const fs = machine.fs9p,
    files = Object.create(null);
  let count = 0,
    total = 0;
  async function walk(path, relative, depth) {
    if (depth > 8) return;
    for (const name of fs.read_dir(path) || []) {
      if (
        !/^[a-zA-Z0-9_а-яА-ЯёЁ-][a-zA-Z0-9_.а-яА-ЯёЁ-]*$/.test(name) ||
        name.includes("..") ||
        [
          "__proto__",
          "constructor",
          "prototype",
          "node_modules",
          "__pycache__",
        ].includes(name)
      )
        continue;
      if (++count > 240) throw Error("Слишком много файлов");
      const full = path + "/" + name,
        rel = relative + name;
      const info = fs.GetInode(fs.SearchPath(full).id),
        mode = info.mode & 61440;
      if (mode === 16384) {
        await walk(full, rel + "/", depth + 1);
        continue;
      }
      if (
        mode !== 32768 ||
        Object.keys(files).length >= 60 ||
        total + info.size > 180000
      )
        continue;
      const bytes = await machine.read_file(full);
      try {
        const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
        if (text.includes("\0")) continue;
        files[rel] = text;
        total += bytes.length;
      } catch {}
    }
  }
  await walk("/" + folder, "", 0);
  return files;
}
async function run({ files, command, manual = false, reset = false }) {
  const fs = machine.fs9p;
  const create = !(manual && terminalFolder && !reset);
  const folder = create ? "work" + job++ : terminalFolder;
  if (manual) terminalFolder = folder;
  if (create) {
    const root = fs.CreateDirectory(folder, 0);
    const dirs = new Map([["", root]]);
    for (const [path, body] of Object.entries(files)) {
      const parts = path.split("/"),
        name = parts.pop();
      let dir = root,
        key = "";
      for (const part of parts) {
        key += "/" + part;
        if (!dirs.has(key)) dirs.set(key, fs.CreateDirectory(part, dir));
        dir = dirs.get(key);
      }
      await fs.CreateBinaryFile(name, dir, encode.encode(body));
    }
  }
  const script = "/cmd" + job++;
  await machine.create_file(script, encode.encode(command + "\n"));
  pending = "__" + crypto.getRandomValues(new Uint32Array(2)).join("") + "__";
  currentRun = { folder, manual };
  const work = "/mnt/" + folder,
    where = "/tmp/slate-cwd-" + folder;
  const setup =
    "export PYTHONHOME=/mnt/usr PYTHONUTF8=1 PYTHONDONTWRITEBYTECODE=1 LD_LIBRARY_PATH=/mnt/usr/lib PATH=/mnt/usr/bin:/mnt/bin:$PATH GIT_EXEC_PATH=/mnt/usr/libexec/git-core GIT_TEMPLATE_DIR=/mnt/usr/share/git-core/templates HOME=/tmp LANG=C.UTF-8;";
  // Source the command so a shell cd affects its own session. Record cwd using a trap.
  const cwd = manual
    ? `cd "${work}"; if [ -f "${where}" ]; then cd "$(cat "${where}")" || cd "${work}"; fi; trap 'pwd > "${where}"' EXIT;`
    : `cd "${work}";`;
  send(
    "echo " +
      pending +
      "; (" +
      setup +
      `export SLATE_PROJECT="${work}";` +
      cwd +
      " . /mnt" +
      script +
      " </dev/null); rc=$?; echo; echo " +
      pending +
      ":$rc",
  );
}
self.onmessage = (e) => run(e.data).catch(fail);
boot();
