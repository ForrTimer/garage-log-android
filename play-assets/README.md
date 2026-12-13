# Play Store graphics

- `icon-512.png`: the 512 × 512 store icon, made from the launcher icon (`icon.html`).
- `feature-1024x500.png`: the feature graphic (`feature.html`).

To remake either after editing its HTML, in Git Bash from this folder:

```
"/c/Program Files/Google/Chrome/Application/chrome.exe" --headless=new --hide-scrollbars --force-device-scale-factor=1 --window-size=1024,500 --screenshot="$(cygpath -w "$PWD")\\feature-1024x500.png" "file:///$(cygpath -w "$PWD")/feature.html"
```

(Use 512,512 and icon.html / icon-512.png for the icon.)
