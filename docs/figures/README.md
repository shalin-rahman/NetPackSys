# Report figures

Each figure has a `.png` (what the report shows) and a `.json` (what draws it).

| File | Figure |
|---|---|
| fig1 | Main parts of NetPackSys |
| figL | Five layers |
| figD | Deployment view |
| figU | Use cases |
| figW1 | Capture workflow |
| figS | Ask-tab sequence |
| figW2 | Evaluation workflow |
| figW3 | Development workflow |
| fig4 | Parser chain |
| fig5 | ERD: evidence store |
| fig6 | ERD: network monitor store |
| fig2 | Safe query pipeline |
| fig3 | Grounded answer pipeline |
| fig7 | Class diagram: capture, parsing, output |
| fig8 | Class diagram: detection and storage |
| fig9 | Class diagram: LLM layer |
| fig10 | Class diagram: viewer (MVP) |

Redraw one figure (PowerShell, no extra software):

    powershell -NoProfile -ExecutionPolicy Bypass -File draw_figure.ps1 -spec fig9.json -out fig9.png

The JSON holds `w`, `h` (pixels), `font`, `boxes` (`x`, `y`, `w`, `h`, `t`, `k` colour a/b/c/d/g, `al` "l" for left text),
`arrows` (`[x1,y1,x2,y2]`, optional 5th item `"d"` dashed with open head, `"n"` plain line, `"dn"` dashed plain) and `labels`.
In `t`, `#` makes the first line bold, `---` draws a divider, `\n` starts a new line.
Keep text at 30 px or more so it is at least 8 pt in print, and keep each figure at most 6 inches wide in Word.
