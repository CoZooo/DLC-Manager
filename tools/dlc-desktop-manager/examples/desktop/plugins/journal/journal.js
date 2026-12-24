const zh = new URLSearchParams(location.search).get("lang") === "zh-CN";
const copy = zh ? {
  title: "出发清单",
  tasks: ["查看整合包公告", "选择适合这台电脑的预设", "补全缺失内容并应用更改"],
  open: "打开预设",
  ready: "准备就绪",
  saved: "已保存",
  saveFailed: "未能保存，请重试。",
  loadFailed: "无法读取清单，请检查插件权限。",
  openFailed: "未能打开预设，请检查插件权限。"
} : {
  title: "Journey checklist",
  tasks: ["Read the modpack notice", "Choose a preset for this computer", "Download missing content and apply changes"],
  open: "Open presets",
  ready: "Ready to play",
  saved: "Saved",
  saveFailed: "Couldn't save. Try again.",
  loadFailed: "Can't read the checklist. Check plugin permissions.",
  openFailed: "Can't open presets. Check plugin permissions."
};
const find = selector => document.querySelector(selector);
const boxes = [...document.querySelectorAll("input")];
const statusLine = find("output");
const button = find("button");
const group = find("fieldset");

document.documentElement.lang = zh ? "zh-CN" : "en-US";
document.title = find("h1").textContent = copy.title;
button.textContent = copy.open;
boxes.forEach((box, index) => box.nextElementSibling.textContent = copy.tasks[index]);

function updateProgress() {
  const done = boxes.filter(box => box.checked);
  find("progress").value = done.length;
  find("#count").textContent = done.length === boxes.length
    ? copy.ready : done.length + " / " + boxes.length;
  return done.map(box => box.value).join(",");
}

async function load() {
  try {
    const info = await dlc.context();
    document.body.classList.toggle("dark", info.theme === "dark");
    find("#pack").textContent = info.packName + (info.version ? " · Minecraft " + info.version : "");
    button.disabled = false;
    const completed = (await dlc.get("completed") || "").split(",");
    boxes.forEach(box => box.checked = completed.includes(box.value));
    updateProgress();
    group.disabled = false;
  } catch {
    statusLine.textContent = copy.loadFailed;
  }
}

group.onchange = async event => {
  group.disabled = button.disabled = true;
  statusLine.textContent = "";
  try {
    await dlc.set("completed", updateProgress());
    statusLine.textContent = copy.saved;
  } catch {
    event.target.checked = !event.target.checked;
    updateProgress();
    statusLine.textContent = copy.saveFailed;
  } finally {
    group.disabled = button.disabled = false;
  }
};

button.onclick = async () => {
  button.disabled = true;
  try {
    await dlc.open("presets");
  } catch {
    statusLine.textContent = copy.openFailed;
    button.disabled = false;
  }
};

load();
