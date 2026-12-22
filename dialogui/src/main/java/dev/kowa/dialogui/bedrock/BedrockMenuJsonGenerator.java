package dev.kowa.dialogui.bedrock;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.kowa.dialogui.api.DialogViewport;
import dev.kowa.dialogui.api.ThemePalette;
import dev.kowa.dialogui.api.dialog.DialogButtonSpec;
import dev.kowa.dialogui.api.dialog.DialogTypeSpec;
import dev.kowa.dialogui.canvas.PixelCanvas;
import dev.kowa.dialogui.canvas.ShaderEffect;
import dev.kowa.dialogui.menu.YamlMenu;
import dev.kowa.dialogui.pack.SpriteAtlas;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.*;

/**
 * Compiles a rendered DialogUI {@link PixelCanvas} (from a {@link YamlMenu}) into a pixel-exact
 * Minecraft Bedrock Edition JSON UI definition ({@code ui/dialogui/<menu_id>.json}) plus a
 * deterministic {@link MenuBlueprint} mapping every interactive button/hitbox to its exact
 * {@code form_buttons} {@code collection_index}.
 */
public final class BedrockMenuJsonGenerator {

    /** Hidden section-code marker prefix routed by {@code ui/server_form.json}. */
    public static final String TITLE_MARKER_PREFIX = "\u00A7d\u00A7u\u00A7i\u00A7";
    public static final String TITLE_MARKER_SUFFIX = "\u00A7r";
    public static final String CUSTOM_FORM_MARKER = TITLE_MARKER_PREFIX + "form" + TITLE_MARKER_SUFFIX;

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    public record ButtonSlot(
        int index,
        int x,
        int y,
        int w,
        int h,
        String defaultLabel,
        String actionId,
        String tooltip,
        boolean hasIcon,
        int tintRgb,
        ShaderEffect effect
    ) {}

    public record MenuBlueprint(
        String menuId,
        String namespace,
        String titleMarker,
        int width,
        int height,
        boolean jsonUiEligible,
        String themeId,
        List<ButtonSlot> buttonSlots,
        String jsonContent,
        Set<String> referencedTextures
    ) {
        public MenuBlueprint {
            buttonSlots = buttonSlots == null ? List.of() : List.copyOf(buttonSlots);
            referencedTextures = referencedTextures == null ? Set.of() : Set.copyOf(referencedTextures);
        }
    }

    private BedrockMenuJsonGenerator() {}

    /** Builds the hidden title marker used by {@code ui/server_form.json} to route {@code menuId}. */
    public static String titleMarkerFor(String menuId) {
        return TITLE_MARKER_PREFIX + sanitizeId(menuId) + TITLE_MARKER_SUFFIX;
    }

    /** Sanitizes a menu ID into a valid Bedrock JSON UI namespace token. */
    public static String sanitizeId(String raw) {
        if (raw == null || raw.isBlank()) return "menu";
        String clean = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (clean.isEmpty()) return "menu";
        if (Character.isDigit(clean.charAt(0))) clean = "m_" + clean;
        return clean;
    }

    /** Compiles a {@link YamlMenu} into a Bedrock JSON UI screen blueprint at {@link DialogViewport#COMPACT}. */
    public static MenuBlueprint compileMenu(YamlMenu menu, SpriteAtlas atlas, ThemePalette theme) {
        Objects.requireNonNull(menu, "menu");
        Objects.requireNonNull(atlas, "atlas");
        ThemePalette resolvedTheme = theme != null ? theme : ThemePalette.OBSIDIAN_CYAN;

        Map<String, Object> state = new LinkedHashMap<>();
        if (menu.stateDefaults() != null) state.putAll(menu.stateDefaults());
        state.put("viewport", DialogViewport.COMPACT.id());
        state.put("theme", resolvedTheme.id());
        state.put(ThemePalette.STATE_KEY, resolvedTheme);
        state.putIfAbsent("player", "Player");

        PixelCanvas canvas = menu.render(atlas, state, null);
        return compileCanvas(menu.id(), canvas, resolvedTheme);
    }

    /** Compiles an already-rendered {@link PixelCanvas} into a Bedrock JSON UI blueprint. */
    public static MenuBlueprint compileCanvas(String menuId, PixelCanvas canvas, ThemePalette theme) {
        Objects.requireNonNull(canvas, "canvas");
        ThemePalette pal = theme != null ? theme : ThemePalette.OBSIDIAN_CYAN;
        String safeId = sanitizeId(menuId);
        String ns = "dialogui_" + safeId;
        String marker = titleMarkerFor(safeId);

        boolean eligible = canvas.inputs().isEmpty()
            && !(canvas.dialogType() instanceof DialogTypeSpec.Confirmation);

        List<PixelCanvas.TextDraw> texts = new ArrayList<>(canvas.textDraws());
        texts.sort(Comparator.comparingInt(PixelCanvas.TextDraw::y).thenComparingInt(PixelCanvas.TextDraw::x));
        List<PixelCanvas.HitRegion> hits = canvas.hitRegions();

        // 1. Collect deterministic button slots matching BedrockFormBridge ordering
        Set<Integer> consumedTextIndices = new HashSet<>();
        List<ButtonSlot> buttonSlots = new ArrayList<>();
        Set<String> seenButtons = new LinkedHashSet<>();

        for (PixelCanvas.HitRegion hit : hits) {
            if (hit == null || hit.actionId() == null || hit.actionId().isBlank() || "noop".equalsIgnoreCase(hit.actionId())) {
                continue;
            }
            StringBuilder labelSb = new StringBuilder();
            int textColor = pal.text();
            ShaderEffect textFx = ShaderEffect.NONE;
            for (int i = 0; i < texts.size(); i++) {
                PixelCanvas.TextDraw td = texts.get(i);
                if (td.x() >= hit.x() - 2 && td.x() < hit.x() + hit.w() + 2
                        && td.y() >= hit.y() - 2 && td.y() < hit.y() + hit.h() + 2) {
                    consumedTextIndices.add(i);
                    String piece = td.text() == null ? "" : td.text().trim();
                    if (!piece.isEmpty()) {
                        if (!labelSb.isEmpty()) labelSb.append(' ');
                        labelSb.append(piece);
                        ShaderEffect fx = ShaderEffect.decode(td.colorRgb());
                        if (fx != ShaderEffect.NONE) textFx = fx;
                        textColor = ShaderEffect.decodeBaseRgb(td.colorRgb());
                    }
                }
            }
            String label = labelSb.toString().trim();
            String tip = hit.tooltip() == null ? "" : plainText(hit.tooltip());
            if (label.isEmpty() && !tip.isEmpty()) {
                int nl = tip.indexOf('\n');
                label = (nl > 0 ? tip.substring(0, nl) : tip).trim();
            }
            if (label.isEmpty()) label = prettifyAction(hit.actionId());
            String dedupKey = label + "\0" + hit.actionId();
            if (seenButtons.add(dedupKey)) {
                buttonSlots.add(new ButtonSlot(
                    buttonSlots.size(), hit.x(), hit.y(), Math.max(8, hit.w()), Math.max(8, hit.h()),
                    label, hit.actionId(), tip, false, textColor, textFx
                ));
            }
        }

        // Append native submit buttons along the bottom row
        int submitY = Math.max(4, canvas.height() - 22);
        int submitCount = canvas.submitButtons().size();
        int submitIdx = 0;
        for (DialogButtonSpec btn : canvas.submitButtons()) {
            if (btn == null || btn.actionId() == null || btn.actionId().isBlank()) continue;
            String label = plainText(btn.label());
            if (label.isBlank()) label = prettifyAction(btn.actionId());
            String dedupKey = label + "\0" + btn.actionId();
            if (seenButtons.add(dedupKey)) {
                int bw = Math.min(Math.max(48, btn.width()), Math.max(48, canvas.width() - 16));
                int spacing = submitCount > 1 ? (canvas.width() - 16) / submitCount : canvas.width();
                int bx = submitCount > 1 ? 8 + submitIdx * spacing + Math.max(0, (spacing - bw) / 2) : (canvas.width() - bw) / 2;
                buttonSlots.add(new ButtonSlot(
                    buttonSlots.size(), bx, submitY, bw, 18,
                    label, btn.actionId(), btn.tooltip() == null ? "" : plainText(btn.tooltip()),
                    false, pal.onAccent(), ShaderEffect.NONE
                ));
                submitIdx++;
            }
        }

        // 2. Build Bedrock JSON UI document
        Set<String> referencedTextures = new LinkedHashSet<>();
        referencedTextures.add("textures/dialogui/panel_9slice");
        referencedTextures.add("textures/dialogui/solid_white");

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("namespace", ns);

        List<Map<String, Object>> canvasControls = new ArrayList<>();

        // Base canvas backdrop panel
        Map<String, Object> bgImg = new LinkedHashMap<>();
        bgImg.put("type", "image");
        bgImg.put("texture", "textures/dialogui/panel_9slice");
        bgImg.put("nineslice_size", List.of(3, 3, 3, 3));
        bgImg.put("color", rgbFloats(pal.bg()));
        bgImg.put("alpha", 0.96);
        bgImg.put("size", List.of("100%", "100%"));
        bgImg.put("layer", 1);
        canvasControls.add(Map.of("canvas_bg", bgImg));

        // Coalesced Layer 1: Sprites / Boxes / Strips
        List<CoalescedSprite> sprites = coalesceSprites(canvas.spriteDraws());
        int spriteLayer = 2;
        int spriteIndex = 0;
        for (CoalescedSprite cs : sprites) {
            if (spriteIndex >= 220) break; // keep per-menu JSON snappy on mobile/consoles
            Map<String, Object> img = new LinkedHashMap<>();
            img.put("type", "image");
            String texPath = resolveBedrockTexture(cs.spriteId, referencedTextures);
            img.put("texture", texPath);
            if ("textures/dialogui/panel_9slice".equals(texPath)) {
                img.put("nineslice_size", List.of(3, 3, 3, 3));
            }
            img.put("anchor_from", "top_left");
            img.put("anchor_to", "top_left");
            img.put("offset", List.of(cs.x, cs.y));
            img.put("size", List.of(cs.w, cs.h));
            ShaderEffect fx = ShaderEffect.decode(cs.tintRgb);
            int baseRgb = ShaderEffect.decodeBaseRgb(cs.tintRgb);
            img.put("color", rgbFloats(baseRgb));
            img.put("layer", spriteLayer);
            if (fx != ShaderEffect.NONE) {
                img.put("anims", List.of("@dialogui_anims.fx_" + fx.key()));
            }
            canvasControls.add(Map.of("sp_" + (spriteIndex++), img));
        }

        // Layer 2: Non-button text labels
        int textIndex = 0;
        for (int i = 0; i < texts.size(); i++) {
            if (consumedTextIndices.contains(i)) continue;
            PixelCanvas.TextDraw td = texts.get(i);
            if (td.text() == null || td.text().isEmpty()) continue;
            Map<String, Object> lbl = new LinkedHashMap<>();
            lbl.put("type", "label");
            lbl.put("text", td.text());
            lbl.put("anchor_from", "top_left");
            lbl.put("anchor_to", "top_left");
            lbl.put("offset", List.of(td.x(), td.y()));
            ShaderEffect fx = ShaderEffect.decode(td.colorRgb());
            int baseRgb = ShaderEffect.decodeBaseRgb(td.colorRgb());
            lbl.put("color", rgbFloats(baseRgb));
            lbl.put("shadow", td.shadow());
            if (td.large()) lbl.put("font_scale_factor", 1.45);
            else if (td.micro()) lbl.put("font_scale_factor", 0.78);
            lbl.put("layer", 6);
            if (fx != ShaderEffect.NONE) {
                lbl.put("anims", List.of("@dialogui_anims.fx_" + fx.key()));
            }
            canvasControls.add(Map.of("txt_" + (textIndex++), lbl));
        }

        // Layer 3: Interactive form_buttons collection controls at exact [x, y, w, h]
        if (!buttonSlots.isEmpty()) {
            List<Map<String, Object>> slotControls = new ArrayList<>();
            for (ButtonSlot slot : buttonSlots) {
                slotControls.add(Map.of("btn_" + slot.index(), buildSlotButtonControl(slot, pal)));
            }
            Map<String, Object> btnLayer = new LinkedHashMap<>();
            btnLayer.put("type", "collection_panel");
            btnLayer.put("collection_name", "form_buttons");
            btnLayer.put("size", List.of("100%", "100%"));
            btnLayer.put("anchor_from", "top_left");
            btnLayer.put("anchor_to", "top_left");
            btnLayer.put("layer", 10);
            btnLayer.put("controls", slotControls);
            canvasControls.add(Map.of("interactive_buttons", btnLayer));
        }

        // Top-right accessible Close button (touch + controller escape)
        Map<String, Object> closeBtn = new LinkedHashMap<>();
        closeBtn.put("type", "button");
        closeBtn.put("anchor_from", "top_right");
        closeBtn.put("anchor_to", "top_right");
        closeBtn.put("offset", List.of(-4, 4));
        closeBtn.put("size", List.of(14, 14));
        closeBtn.put("layer", 20);
        closeBtn.put("focus_enabled", true);
        closeBtn.put("button_mappings", List.of(
            Map.of(
                "from_button_id", "button.menu_select",
                "to_button_id", "button.menu_exit",
                "mapping_type", "pressed"
            ),
            Map.of(
                "from_button_id", "button.menu_ok",
                "to_button_id", "button.menu_exit",
                "mapping_type", "focused"
            )
        ));
        closeBtn.put("controls", List.of(
            Map.of("bg", Map.of(
                "type", "image",
                "texture", "textures/dialogui/panel_9slice",
                "nineslice_size", List.of(3, 3, 3, 3),
                "color", rgbFloats(pal.danger()),
                "alpha", 0.85,
                "size", List.of("100%", "100%")
            )),
            Map.of("x_lbl", Map.of(
                "type", "label",
                "text", "×",
                "color", List.of(1.0, 1.0, 1.0),
                "anchor_from", "center",
                "anchor_to", "center"
            ))
        ));
        canvasControls.add(Map.of("close_button", closeBtn));

        // Centered DialogUI canvas container
        Map<String, Object> canvasPanel = new LinkedHashMap<>();
        canvasPanel.put("type", "panel");
        canvasPanel.put("size", List.of(canvas.width(), canvas.height()));
        canvasPanel.put("anchor_from", "center");
        canvasPanel.put("anchor_to", "center");
        canvasPanel.put("layer", 2);
        canvasPanel.put("controls", canvasControls);

        // Fullscreen scrim + centered canvas
        Map<String, Object> scrim = new LinkedHashMap<>();
        scrim.put("type", "image");
        scrim.put("texture", "textures/dialogui/solid_white");
        scrim.put("color", List.of(0.03, 0.04, 0.06));
        scrim.put("alpha", 0.68);
        scrim.put("size", List.of("100%", "100%"));
        scrim.put("layer", 1);

        Map<String, Object> rootPanel = new LinkedHashMap<>();
        rootPanel.put("type", "panel");
        rootPanel.put("size", List.of("100%", "100%"));
        rootPanel.put("controls", List.of(
            Map.of("scrim", scrim),
            Map.of("canvas_frame", canvasPanel)
        ));
        doc.put("root_panel", rootPanel);

        String json = GSON.toJson(doc);
        return new MenuBlueprint(
            menuId, ns, marker, canvas.width(), canvas.height(),
            eligible, pal.id(), buttonSlots, json, referencedTextures
        );
    }

    private static Map<String, Object> buildSlotButtonControl(ButtonSlot slot, ThemePalette pal) {
        Map<String, Object> btn = new LinkedHashMap<>();
        btn.put("type", "button");
        btn.put("collection_index", slot.index());
        btn.put("anchor_from", "top_left");
        btn.put("anchor_to", "top_left");
        btn.put("offset", List.of(slot.x(), slot.y()));
        btn.put("size", List.of(slot.w(), slot.h()));
        btn.put("focus_enabled", true);
        btn.put("default_control", "default");
        btn.put("hover_control", "hover");
        btn.put("pressed_control", "pressed");
        btn.put("button_mappings", List.of(
            Map.of(
                "from_button_id", "button.menu_select",
                "to_button_id", "button.form_button_click",
                "mapping_type", "pressed"
            ),
            Map.of(
                "from_button_id", "button.menu_ok",
                "to_button_id", "button.form_button_click",
                "mapping_type", "focused"
            )
        ));

        Map<String, Object> defState = new LinkedHashMap<>();
        defState.put("type", "image");
        defState.put("texture", "textures/dialogui/panel_9slice");
        defState.put("nineslice_size", List.of(3, 3, 3, 3));
        defState.put("color", rgbFloats(pal.border()));
        defState.put("alpha", 0.08);
        defState.put("size", List.of("100%", "100%"));

        Map<String, Object> hoverState = new LinkedHashMap<>();
        hoverState.put("type", "image");
        hoverState.put("texture", "textures/dialogui/panel_9slice");
        hoverState.put("nineslice_size", List.of(3, 3, 3, 3));
        hoverState.put("color", rgbFloats(pal.primary()));
        hoverState.put("alpha", 0.32);
        hoverState.put("size", List.of("100%", "100%"));

        Map<String, Object> pressedState = new LinkedHashMap<>();
        pressedState.put("type", "image");
        pressedState.put("texture", "textures/dialogui/panel_9slice");
        pressedState.put("nineslice_size", List.of(3, 3, 3, 3));
        pressedState.put("color", rgbFloats(pal.primarySoft()));
        pressedState.put("alpha", 0.48);
        pressedState.put("size", List.of("100%", "100%"));

        // Dynamic button image (populated if Cumulus FormImage PATH/URL is sent)
        Map<String, Object> iconImg = new LinkedHashMap<>();
        iconImg.put("type", "image");
        iconImg.put("size", List.of(Math.min(16, Math.max(8, slot.h() - 4)), Math.min(16, Math.max(8, slot.h() - 4))));
        iconImg.put("anchor_from", "left_middle");
        iconImg.put("anchor_to", "left_middle");
        iconImg.put("offset", List.of(3, 0));
        iconImg.put("bindings", List.of(
            Map.of(
                "binding_name", "#form_button_texture",
                "binding_name_override", "#texture",
                "binding_type", "collection",
                "binding_collection_name", "form_buttons"
            ),
            Map.of(
                "binding_name", "#form_button_texture_file_system",
                "binding_name_override", "#texture_file_system",
                "binding_type", "collection",
                "binding_collection_name", "form_buttons"
            ),
            Map.of(
                "binding_type", "view",
                "source_property_name", "(not (#texture = ''))",
                "target_property_name", "#visible"
            )
        ));

        // Dynamic button text bound to #form_button_text for this collection_index
        Map<String, Object> labelCtrl = new LinkedHashMap<>();
        labelCtrl.put("type", "label");
        labelCtrl.put("text", "#form_button_text");
        labelCtrl.put("color", rgbFloats(slot.tintRgb()));
        labelCtrl.put("shadow", true);
        labelCtrl.put("anchor_from", "center");
        labelCtrl.put("anchor_to", "center");
        labelCtrl.put("text_alignment", "center");
        labelCtrl.put("font_scale_factor", slot.h() <= 16 ? 0.82 : 0.95);
        if (slot.effect() != null && slot.effect() != ShaderEffect.NONE) {
            labelCtrl.put("anims", List.of("@dialogui_anims.fx_" + slot.effect().key()));
        }
        labelCtrl.put("bindings", List.of(
            Map.of(
                "binding_name", "#form_button_text",
                "binding_type", "collection",
                "binding_collection_name", "form_buttons"
            )
        ));

        btn.put("controls", List.of(
            Map.of("default", defState),
            Map.of("hover", hoverState),
            Map.of("pressed", pressedState),
            Map.of("btn_icon", iconImg),
            Map.of("btn_label", labelCtrl)
        ));
        return btn;
    }

    private record CoalescedSprite(String spriteId, int x, int y, int w, int h, int tintRgb) {}

    /**
     * Coalesces adjacent horizontal {@code px_*} strips sharing the same {@code (y, h, tintRgb)}
     * and filters out invisible hitboxes so Bedrock JSON UI stays lean and fast.
     */
    private static List<CoalescedSprite> coalesceSprites(List<PixelCanvas.SpriteDraw> draws) {
        List<CoalescedSprite> out = new ArrayList<>();
        for (PixelCanvas.SpriteDraw d : draws) {
            if (d == null || d.sprite() == null) continue;
            String id = d.sprite().id();
            if (id.startsWith("hit_")) continue;
            int w = Math.max(1, d.sprite().width());
            int h = Math.max(1, d.sprite().height());
            boolean isSolid = id.startsWith("px_") || id.startsWith("wt_r_");
            if (isSolid && !out.isEmpty()) {
                CoalescedSprite prev = out.get(out.size() - 1);
                if ((prev.spriteId.startsWith("px_") || prev.spriteId.startsWith("wt_r_"))
                        && prev.y == d.y() && prev.h == h && prev.tintRgb == d.tintRgb()
                        && prev.x + prev.w == d.x()) {
                    out.set(out.size() - 1, new CoalescedSprite("px_solid", prev.x, prev.y, prev.w + w, prev.h, prev.tintRgb));
                    continue;
                }
            }
            out.add(new CoalescedSprite(id, d.x(), d.y(), w, h, d.tintRgb()));
        }
        return out;
    }

    private static String resolveBedrockTexture(String spriteId, Set<String> referenced) {
        if (spriteId == null || spriteId.isEmpty() || spriteId.startsWith("px_") || spriteId.startsWith("wt_r_")
                || spriteId.startsWith("wt9_c") || spriteId.startsWith("wt9_t") || spriteId.startsWith("wt9_b")
                || spriteId.startsWith("wt9_l") || spriteId.startsWith("wt9_r")) {
            return "textures/dialogui/solid_white";
        }
        if (spriteId.startsWith("wt_f_") || spriteId.startsWith("wt_b_") || spriteId.startsWith("wt_s_")
                || spriteId.startsWith("wb_")) {
            return "textures/dialogui/panel_9slice";
        }
        String path = "textures/dialogui/" + spriteId;
        referenced.add(path);
        return path;
    }

    /** Generates the shared 60 FPS Bedrock JSON UI animation library ({@code ui/dialogui/_animations.json}). */
    public static String generateAnimationsJson() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("namespace", "dialogui_anims");

        // pulse: smooth breathing alpha
        doc.put("fx_pulse", Map.of(
            "anim_type", "alpha",
            "duration", 1.1,
            "from", 0.65,
            "to", 1.0,
            "easing", "in_out_sine",
            "next", "@dialogui_anims.fx_pulse_back"
        ));
        doc.put("fx_pulse_back", Map.of(
            "anim_type", "alpha",
            "duration", 1.1,
            "from", 1.0,
            "to", 0.65,
            "easing", "in_out_sine",
            "next", "@dialogui_anims.fx_pulse"
        ));

        // shimmer: crisp highlight glint pulse
        doc.put("fx_shimmer", Map.of(
            "anim_type", "alpha",
            "duration", 0.85,
            "from", 0.78,
            "to", 1.0,
            "easing", "in_out_quad",
            "next", "@dialogui_anims.fx_shimmer_back"
        ));
        doc.put("fx_shimmer_back", Map.of(
            "anim_type", "alpha",
            "duration", 0.85,
            "from", 1.0,
            "to", 0.78,
            "easing", "in_out_quad",
            "next", "@dialogui_anims.fx_shimmer"
        ));

        // wave: gentle vertical float
        doc.put("fx_wave", Map.of(
            "anim_type", "offset",
            "duration", 0.9,
            "from", List.of(0, -1),
            "to", List.of(0, 1),
            "easing", "in_out_sine",
            "next", "@dialogui_anims.fx_wave_back"
        ));
        doc.put("fx_wave_back", Map.of(
            "anim_type", "offset",
            "duration", 0.9,
            "from", List.of(0, 1),
            "to", List.of(0, -1),
            "easing", "in_out_sine",
            "next", "@dialogui_anims.fx_wave"
        ));

        // rainbow: smooth 3-phase chroma cycle
        doc.put("fx_rainbow", Map.of(
            "anim_type", "color",
            "duration", 1.2,
            "from", List.of(0.30, 0.79, 0.94),
            "to", List.of(0.96, 0.77, 0.32),
            "easing", "linear",
            "next", "@dialogui_anims.fx_rainbow_2"
        ));
        doc.put("fx_rainbow_2", Map.of(
            "anim_type", "color",
            "duration", 1.2,
            "from", List.of(0.96, 0.77, 0.32),
            "to", List.of(0.69, 0.43, 0.96),
            "easing", "linear",
            "next", "@dialogui_anims.fx_rainbow_3"
        ));
        doc.put("fx_rainbow_3", Map.of(
            "anim_type", "color",
            "duration", 1.2,
            "from", List.of(0.69, 0.43, 0.96),
            "to", List.of(0.30, 0.79, 0.94),
            "easing", "linear",
            "next", "@dialogui_anims.fx_rainbow"
        ));

        return GSON.toJson(doc);
    }

    /** Generates the non-invasive {@code ui/server_form.json} router preserving vanilla and third-party forms. */
    public static String generateServerFormRouterJson(Collection<MenuBlueprint> blueprints, ThemePalette defaultTheme) {
        ThemePalette pal = defaultTheme != null ? defaultTheme : ThemePalette.OBSIDIAN_CYAN;
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("namespace", "server_form");

        List<Map<String, Object>> longFormControls = new ArrayList<>();

        // 1. Default vanilla long_form (hidden ONLY when DialogUI's hidden marker is present)
        Map<String, Object> defaultLong = new LinkedHashMap<>();
        defaultLong.put("$title_panel", "common_dialogs.standard_title_label");
        defaultLong.put("$title_size", List.of("100% - 14px", 10));
        defaultLong.put("size", List.of(225, 200));
        defaultLong.put("$text_name", "#title_text");
        defaultLong.put("$title_text_binding_type", "none");
        defaultLong.put("$child_control", "server_form.long_form_panel");
        defaultLong.put("layer", 2);
        defaultLong.put("bindings", List.of(
            Map.of("binding_name", "#title_text"),
            Map.of(
                "binding_type", "view",
                "source_property_name", "((#title_text - '" + TITLE_MARKER_PREFIX + "') = #title_text)",
                "target_property_name", "#visible"
            )
        ));
        longFormControls.add(Map.of("default_long_form@common_dialogs.main_panel_no_buttons", defaultLong));

        // 2. Compiled DialogUI pixel-exact panels routed by exact hidden title marker
        if (blueprints != null) {
            for (MenuBlueprint bp : blueprints) {
                if (bp == null || !bp.jsonUiEligible()) continue;
                Map<String, Object> customPanel = new LinkedHashMap<>();
                customPanel.put("layer", 3);
                customPanel.put("bindings", List.of(
                    Map.of("binding_name", "#title_text"),
                    Map.of(
                        "binding_type", "view",
                        "source_property_name", "(not ((#title_text - '" + bp.titleMarker() + "') = #title_text))",
                        "target_property_name", "#visible"
                    )
                ));
                longFormControls.add(Map.of(
                    "dialogui_" + sanitizeId(bp.menuId()) + "@" + bp.namespace() + ".root_panel",
                    customPanel
                ));
            }
        }

        doc.put("long_form", Map.of(
            "type", "panel",
            "size", List.of("100%", "100%"),
            "controls", longFormControls
        ));

        // 3. Themed CustomForm backdrop enhancement when tagged with CUSTOM_FORM_MARKER
        Map<String, Object> themedCustomBackdrop = new LinkedHashMap<>();
        themedCustomBackdrop.put("type", "image");
        themedCustomBackdrop.put("texture", "textures/dialogui/panel_9slice");
        themedCustomBackdrop.put("nineslice_size", List.of(3, 3, 3, 3));
        themedCustomBackdrop.put("color", rgbFloats(pal.surface()));
        themedCustomBackdrop.put("alpha", 0.94);
        themedCustomBackdrop.put("size", List.of(240, 214));
        themedCustomBackdrop.put("anchor_from", "center");
        themedCustomBackdrop.put("anchor_to", "center");
        themedCustomBackdrop.put("layer", 1);
        themedCustomBackdrop.put("bindings", List.of(
            Map.of("binding_name", "#title_text"),
            Map.of(
                "binding_type", "view",
                "source_property_name", "(not ((#title_text - '" + CUSTOM_FORM_MARKER + "') = #title_text))",
                "target_property_name", "#visible"
            )
        ));
        doc.put("dialogui_custom_form_backdrop", themedCustomBackdrop);

        return GSON.toJson(doc);
    }

    static List<Double> rgbFloats(int rgb) {
        double r = Math.round((((rgb >>> 16) & 0xFF) / 255.0d) * 1000.0d) / 1000.0d;
        double g = Math.round((((rgb >>> 8) & 0xFF) / 255.0d) * 1000.0d) / 1000.0d;
        double b = Math.round(((rgb & 0xFF) / 255.0d) * 1000.0d) / 1000.0d;
        return List.of(r, g, b);
    }

    private static String plainText(Component c) {
        if (c == null) return "";
        try {
            String s = PlainTextComponentSerializer.plainText().serialize(c);
            return s == null ? "" : s.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String prettifyAction(String action) {
        if (action == null || action.isBlank()) return "Select";
        String first = action.split(";")[0].trim();
        int colon = first.indexOf(':');
        String raw = (colon > 0 && colon < first.length() - 1) ? first.substring(colon + 1) : first;
        String[] parts = raw.replace('-', ' ').replace('_', ' ').trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) sb.append(p.substring(1));
        }
        return sb.isEmpty() ? "Select" : sb.toString();
    }
}
