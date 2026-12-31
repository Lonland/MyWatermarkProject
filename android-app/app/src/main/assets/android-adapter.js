(() => {
  "use strict";
  const bridge = window.AndroidSave;
  if (!bridge) return;
  let saving = false;
  const status = document.createElement("p");
  status.className = "status";
  status.setAttribute("role", "status");
  status.setAttribute("aria-live", "polite");
  const exportStack = document.querySelector("#exportGroup > .stack");
  exportStack.prepend(status);

  const folder = document.getElementById("assetFolder").closest("label");
  folder.hidden = true;
  const note = document.createElement("p");
  note.className = "meta";
  note.textContent = "安卓版暂不支持按文件夹导入素材；可使用内置素材，或在编辑图层中选择单张图片。";
  folder.after(note);

  const instruction = document.querySelector("#batchImagesReady > p.meta:not([id])");
  instruction.textContent = "点击每张图片的“保存”，在系统窗口选择保存位置。";
  const observer = new MutationObserver(() => {
    for (const row of document.querySelectorAll(".batch-item")) {
      const links = row.querySelectorAll("a");
      if (links.length < 2) continue;
      links[0].textContent = "保存";
      links[0].setAttribute("aria-label", "保存 " + row.querySelector("span").textContent);
      links[1].hidden = true;
    }
  });
  observer.observe(document.getElementById("batchImageList"), {childList:true});
  const previewStatus = document.getElementById("status");
  new MutationObserver(() => {
    const messages = {
      "图片已生成，请逐张下载或打开保存。":"图片已生成，请逐张点击保存并选择位置。",
      "图片已生成。如果未自动下载，请检查浏览器下载设置。":"正在打开系统保存窗口，请选择位置。",
      "ZIP 已生成，请点击下载。":"ZIP 已生成，请点击下载并选择位置。"
    };
    const replacement = messages[previewStatus.textContent];
    if (replacement) previewStatus.textContent = replacement;
  }).observe(previewStatus, {childList:true});

  function readChunk(blob) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result).split(",", 2)[1]);
      reader.onerror = () => reject(new Error("无法读取生成的文件。"));
      reader.readAsDataURL(blob);
    });
  }
  window.androidSaveResult = message => {
    saving = false;
    status.textContent = message;
  };
  document.addEventListener("click", async event => {
    const link = event.target.closest("a[download]");
    if (!link || !link.href.startsWith("blob:")) return;
    event.preventDefault();
    event.stopPropagation();
    if (saving) { status.textContent = "请先完成或取消当前保存。"; return; }
    saving = true;
    let started = false;
    try {
      const response = await fetch(link.href);
      if (!response.ok) throw new Error("生成的文件已失效，请重新生成。");
      const blob = await response.blob();
      const name = link.download || "watermarked.png";
      const mime = blob.type;
      let error = bridge.begin(name, mime);
      if (error) throw new Error(error);
      started = true;
      const size = 96 * 1024;
      for (let offset = 0; offset < blob.size; offset += size) {
        const data = await readChunk(blob.slice(offset, offset + size));
        error = bridge.append(data);
        if (error) throw new Error(error);
        status.textContent = "准备保存：" + Math.min(100, Math.round((offset + size) / blob.size * 100)) + "%";
        await new Promise(resolve => setTimeout(resolve, 0));
      }
      error = bridge.finish(name, mime);
      if (error) throw new Error(error);
      status.textContent = "请选择保存位置；取消不会保存文件。";
    } catch (error) {
      if (started) bridge.abort();
      saving = false;
      status.textContent = "保存失败：" + (error.message || "请重试。");
    }
  }, true);
})();
