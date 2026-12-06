# The cfc logo

The sources of the plugin's icons: the logo of the cfc desktop application, a yellow lightning "F",
copied unchanged from `assets/` of
[context-file-concat](https://github.com/src-dbgr/context-file-concat) (as of its commit `13f71fc`).
Same owner, same license as this repository (MIT).

| File                              | What                                              |
| --------------------------------- | ------------------------------------------------- |
| `flash_no_bg_squircle_logo.svg`   | the logo on its black squircle, 500×500           |
| `flash_no_bg_logo_small.svg`      | the lightning alone, 24×24                        |

The icons in `src/main/resources` are drawn from these by hand (the same path data, scaled; no
style attributes, no raster):

| Icon                                              | From                | How                                                                 |
| ------------------------------------------------- | ------------------- | ------------------------------------------------------------------- |
| `META-INF/pluginIcon.svg` (40×40)                 | the squircle logo   | scaled to 36×36 with the 2 px of free space the Marketplace asks for |
| `META-INF/pluginIcon_dark.svg`                    | the squircle logo   | the same, with a thin lighter outline: the black squircle would sink into the dark background of the plugin list |
| `icons/cfc.svg`, `cfc_dark.svg` (16×16)           | the lightning alone | in the yellow of the IDE's icon palette for each theme, which reads on its backgrounds; the brand yellow is too pale on white |
| `icons/toolWindow*.svg` (13×13, 20×20)            | the lightning alone | monochrome in the grey of tool window icons, as the platform asks: it recolours such an icon when the tool window is active |
