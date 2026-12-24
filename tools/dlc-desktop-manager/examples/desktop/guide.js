const language = new URLSearchParams(location.search).get("lang") || navigator.language;
const zh = language.startsWith("zh");
const notes = zh ? [
  "从首页选择预设，找到适合这台电脑的配置。",
  "进入世界前先查阅公告，了解当前版本的变化。",
  "关闭手册，使用快捷操作检查实例目录。"
] : [
  document.querySelector("#tip").textContent,
  "Read the notice before joining a world to see what changed in this release.",
  "Close the guide and use the quick actions menu to run diagnostics."
];
const button = document.querySelector("button");
if (zh) {
  document.documentElement.lang = "zh";
  document.querySelector("#heading").textContent = "出发之前";
  button.textContent = "下一条 →";
}
function show(index) {
  document.querySelector("#chapter").textContent = "0" + (index + 1) + (zh ? " / 探索手册" : " / FIELD NOTES");
  document.querySelector("#tip").textContent = notes[index];
  button.onclick = () => show((index + 1) % notes.length);
}
show(0);
