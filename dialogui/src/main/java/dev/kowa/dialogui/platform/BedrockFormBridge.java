package dev.kowa.dialogui.platform;

import dev.kowa.dialogui.api.dialog.DialogButtonSpec;
import dev.kowa.dialogui.api.dialog.DialogInputSpec;
import dev.kowa.dialogui.api.dialog.DialogTypeSpec;
import dev.kowa.dialogui.bedrock.BedrockMenuJsonGenerator;
import dev.kowa.dialogui.canvas.PixelCanvas;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Zero-dependency reflection bridge to Geyser/Floodgate + Cumulus Forms.
 * <p>
 * Supports dual-mode delivery for Bedrock players:
 * <ul>
 *   <li><b>JSON UI Parity Mode</b>: when a compiled {@link BedrockMenuJsonGenerator.MenuBlueprint}
 *       is present and the menu has no mixed native inputs, tags the wire title with the hidden
 *       {@code §d§u§i§<menu_id>§r} marker and aligns {@code SimpleForm} button slots 1:1 with the
 *       compiled {@code form_buttons} {@code collection_index} layout (including {@code FormImage}
 *       pack paths and HTTPS URLs).</li>
 *   <li><b>Styled CustomForm Mode</b>: menus with {@code inputs:} tag the wire title with
 *       {@code §d§u§i§form§r} for themed Bedrock form backdrops.</li>
 *   <li><b>Zero-Pack Fallback Mode</b>: translates any {@link PixelCanvas} into standard Cumulus
 *       {@code SimpleForm}, {@code ModalForm}, or {@code CustomForm} with zero pack requirements.</li>
 * </ul>
 */
public final class BedrockFormBridge {

    public enum FormKind { SIMPLE, MODAL, CUSTOM }

    public record FormButton(String label, String action, String imageType, String imageData) {
        public FormButton(String label, String action) {
            this(label, action, null, null);
        }

        public boolean hasImage() {
            return imageType != null && !imageType.isBlank() && imageData != null && !imageData.isBlank();
        }
    }

    public record FormInput(
        String key,
        String kind,
        String label,
        String initialText,
        boolean initialBool,
        float min,
        float max,
        float step,
        float initialFloat,
        List<String> options,
        List<String> optionIds,
        int initialOptionIndex
    ) {}

    public record TranslatedForm(
        FormKind kind,
        String title,
        String content,
        List<FormButton> buttons,
        List<FormInput> inputs,
        String submitAction,
        String cancelAction,
        boolean jsonUiMode,
        String routingMarker,
        String menuId
    ) {
        public TranslatedForm {
            title = title == null ? "" : title;
            content = content == null ? "" : content;
            buttons = buttons == null ? List.of() : List.copyOf(buttons);
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
            routingMarker = routingMarker == null ? "" : routingMarker;
            menuId = menuId == null ? "" : menuId;
        }

        public TranslatedForm(FormKind kind, String title, String content, List<FormButton> buttons,
                              List<FormInput> inputs, String submitAction, String cancelAction) {
            this(kind, title, content, buttons, inputs, submitAction, cancelAction, false, "", "");
        }

        /** Title sent over the wire to Cumulus, prefixed with the hidden JSON UI routing marker when active. */
        public String wireTitle() {
            return routingMarker.isEmpty() ? title : (routingMarker + title);
        }
    }

    /** Test seam allowing headless unit tests to simulate Floodgate/Bedrock players without the Floodgate JAR. */
    public interface TestBridge {
        boolean isBedrockPlayer(Player player);
        default boolean isBedrockUuid(UUID uuid) { return false; }
        boolean sendForm(Player player, TranslatedForm form,
                         BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed);
    }

    private static volatile TestBridge testBridge;
    private static volatile boolean floodgateChecked;
    private static volatile Class<?> floodgateApiClass;
    private static volatile Method getInstanceMethod;
    private static volatile Method isFloodgatePlayerMethod;
    private static volatile Method sendFormMethod;

    private BedrockFormBridge() {}

    public static void setTestBridge(TestBridge bridge) {
        testBridge = bridge;
    }

    public static void clearTestBridge() {
        testBridge = null;
    }

    /** Returns {@code true} if {@code player} is connected through Floodgate/Geyser (or matched by test bridge). */
    public static boolean isBedrockPlayer(Player player) {
        if (player == null) return false;
        TestBridge tb = testBridge;
        if (tb != null) return tb.isBedrockPlayer(player);
        try {
            return isBedrockUuid(player.getUniqueId());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Returns {@code true} if {@code uuid} belongs to a Floodgate/Geyser Bedrock connection (safe pre-join). */
    public static boolean isBedrockUuid(UUID uuid) {
        if (uuid == null) return false;
        TestBridge tb = testBridge;
        if (tb != null) return tb.isBedrockUuid(uuid);
        ensureFloodgateReflection();
        if (getInstanceMethod == null || isFloodgatePlayerMethod == null) return false;
        try {
            Object api = getInstanceMethod.invoke(null);
            if (api == null) return false;
            Object res = isFloodgatePlayerMethod.invoke(api, uuid);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Returns {@code true} if {@code url} is a non-blank HTTPS URL (required by Bedrock consoles/mobile). */
    public static boolean isValidHttpsUrl(String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        return trimmed.length() > 8 && trimmed.regionMatches(true, 0, "https://", 0, 8);
    }

    /** Appends a cache-busting query token ({@code ?v=<hash>}) so Bedrock clients do not serve stale URL images. */
    public static String appendCacheBuster(String url, String hashToken) {
        if (!isValidHttpsUrl(url)) return null;
        String cleanUrl = url.trim();
        if (hashToken == null || hashToken.isBlank()) return cleanUrl;
        String sep = cleanUrl.indexOf('?') >= 0 ? "&" : "?";
        return cleanUrl + sep + "v=" + hashToken.trim();
    }

    /** Builds a Bedrock {@code SimpleForm} previewing a dynamic HTTPS image (used by {@code showImage}). */
    public static TranslatedForm buildImageForm(String title, String httpsImageUrl) {
        String cleanTitle = (title == null || title.isBlank()) ? "Image Preview" : title.trim();
        FormButton btn = isValidHttpsUrl(httpsImageUrl)
            ? new FormButton("Close", "close", "url", httpsImageUrl.trim())
            : new FormButton("Close", "close");
        return new TranslatedForm(FormKind.SIMPLE, cleanTitle, "", List.of(btn), List.of(), null, "close", false, "", "__image");
    }

    private static Class<?> loadFloodgateClass(String name) throws ClassNotFoundException {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException first) {
            try {
                if (Bukkit.getServer() != null) {
                    for (String pluginName : new String[]{"floodgate", "Geyser-Spigot", "Geyser-Paper"}) {
                        Plugin p = Bukkit.getPluginManager().getPlugin(pluginName);
                        if (p != null) {
                            try {
                                return Class.forName(name, true, p.getClass().getClassLoader());
                            } catch (ClassNotFoundException ignored) {}
                        }
                    }
                }
            } catch (Throwable ignored) {}
            throw first;
        }
    }

    private static void ensureFloodgateReflection() {
        if (floodgateChecked) return;
        floodgateChecked = true;
        try {
            Class<?> apiCls = loadFloodgateClass("org.geysermc.floodgate.api.FloodgateApi");
            Method getInst = apiCls.getMethod("getInstance");
            Method isFp = apiCls.getMethod("isFloodgatePlayer", UUID.class);
            Method send = null;
            for (Method m : apiCls.getMethods()) {
                if ("sendForm".equals(m.getName()) && m.getParameterCount() == 2
                    && m.getParameterTypes()[0] == UUID.class
                    && m.getParameterTypes()[1].getName().contains("Form")) {
                    // Prefer the Form (not FormBuilder) overload when present
                    if (send == null || !m.getParameterTypes()[1].getSimpleName().contains("Builder")) {
                        send = m;
                    }
                }
            }
            floodgateApiClass = apiCls;
            getInstanceMethod = getInst;
            isFloodgatePlayerMethod = isFp;
            sendFormMethod = send;
        } catch (Throwable ignored) {
            floodgateApiClass = null;
            getInstanceMethod = null;
            isFloodgatePlayerMethod = null;
            sendFormMethod = null;
        }
    }

    /** Translates a rendered {@link PixelCanvas} into a structured Bedrock form model (zero-pack fallback mode). */
    public static TranslatedForm translateCanvas(String menuId, PixelCanvas canvas) {
        return translateCanvas(menuId, canvas, null, null);
    }

    /**
     * Translates a rendered {@link PixelCanvas} into a Bedrock form model, activating pixel-exact
     * JSON UI routing when {@code blueprint} is eligible and attaching pack/HTTPS {@code FormImage}
     * references when available.
     */
    public static TranslatedForm translateCanvas(
        String menuId,
        PixelCanvas canvas,
        BedrockMenuJsonGenerator.MenuBlueprint blueprint,
        String publicImageUrl
    ) {
        if (canvas == null) {
            return new TranslatedForm(FormKind.SIMPLE, prettify(menuId), "", List.of(new FormButton("Close", "close")), List.of(), null, "close", false, "", menuId == null ? "" : menuId);
        }
        String title = plainText(canvas.title());
        if (title.isBlank()) title = plainText(canvas.externalTitle());
        if (title.isBlank()) title = prettify(menuId);

        List<PixelCanvas.TextDraw> texts = new ArrayList<>(canvas.textDraws());
        texts.sort(Comparator.comparingInt(PixelCanvas.TextDraw::y).thenComparingInt(PixelCanvas.TextDraw::x));
        List<PixelCanvas.HitRegion> hits = canvas.hitRegions();

        // 0. JSON UI Parity Mode: exact 1:1 slot alignment with compiled ui/dialogui/<menu>.json
        if (blueprint != null && blueprint.jsonUiEligible()
                && canvas.inputs().isEmpty()
                && !(canvas.dialogType() instanceof DialogTypeSpec.Confirmation)) {
            Set<Integer> consumedTextIndices = new HashSet<>();
            List<FormButton> slotButtons = new ArrayList<>(blueprint.buttonSlots().size());
            boolean hasHttpsImg = isValidHttpsUrl(publicImageUrl);

            for (BedrockMenuJsonGenerator.ButtonSlot slot : blueprint.buttonSlots()) {
                StringBuilder liveLabel = new StringBuilder();
                for (int i = 0; i < texts.size(); i++) {
                    PixelCanvas.TextDraw td = texts.get(i);
                    if (td.x() >= slot.x() - 2 && td.x() < slot.x() + slot.w() + 2
                            && td.y() >= slot.y() - 2 && td.y() < slot.y() + slot.h() + 2) {
                        consumedTextIndices.add(i);
                        String piece = td.text() == null ? "" : td.text().trim();
                        if (!piece.isEmpty()) {
                            if (!liveLabel.isEmpty()) liveLabel.append(' ');
                            liveLabel.append(piece);
                        }
                    }
                }
                String label = liveLabel.toString().trim();
                if (label.isEmpty()) label = slot.defaultLabel();

                String action = resolveLiveSlotAction(slot, hits, canvas.submitButtons());
                String imgType = null;
                String imgData = null;
                String iconSprite = findSlotIconSprite(canvas.spriteDraws(), slot.x(), slot.y(), slot.w(), slot.h());
                if (iconSprite != null) {
                    imgType = "path";
                    imgData = "textures/dialogui/" + iconSprite + ".png";
                } else if (hasHttpsImg && slot.index() == 0) {
                    imgType = "url";
                    imgData = publicImageUrl.trim();
                }
                slotButtons.add(new FormButton(label, action, imgType, imgData));
            }

            String contentStr = assembleContent(texts, consumedTextIndices, title);
            return new TranslatedForm(
                FormKind.SIMPLE,
                title,
                contentStr,
                slotButtons,
                List.of(),
                null,
                "close",
                true,
                blueprint.titleMarker(),
                blueprint.menuId()
            );
        }

        Set<Integer> consumedTextIndices = new HashSet<>();
        List<FormButton> buttons = new ArrayList<>();
        Set<String> seenButtons = new LinkedHashSet<>();

        // 1. Convert clickable hitboxes into labeled buttons
        for (PixelCanvas.HitRegion hit : hits) {
            if (hit == null || hit.actionId() == null || hit.actionId().isBlank() || "noop".equalsIgnoreCase(hit.actionId())) {
                continue;
            }
            StringBuilder labelSb = new StringBuilder();
            for (int i = 0; i < texts.size(); i++) {
                PixelCanvas.TextDraw td = texts.get(i);
                int tx = td.x();
                int ty = td.y();
                if (tx >= hit.x() - 2 && tx < hit.x() + hit.w() + 2
                    && ty >= hit.y() - 2 && ty < hit.y() + hit.h() + 2) {
                    consumedTextIndices.add(i);
                    String piece = td.text() == null ? "" : td.text().trim();
                    if (!piece.isEmpty()) {
                        if (!labelSb.isEmpty()) labelSb.append(' ');
                        labelSb.append(piece);
                    }
                }
            }
            String label = labelSb.toString().trim();
            if (label.isEmpty() && hit.tooltip() != null) {
                String tip = plainText(hit.tooltip());
                int nl = tip.indexOf('\n');
                label = (nl > 0 ? tip.substring(0, nl) : tip).trim();
            }
            if (label.isEmpty()) label = prettifyAction(hit.actionId());
            String dedupKey = label + "\0" + hit.actionId();
            if (seenButtons.add(dedupKey)) {
                String imgType = null;
                String imgData = null;
                if (isValidHttpsUrl(publicImageUrl) && buttons.isEmpty()) {
                    imgType = "url";
                    imgData = publicImageUrl.trim();
                }
                buttons.add(new FormButton(label, hit.actionId(), imgType, imgData));
            }
        }

        // 2. Append native submit/action buttons
        for (DialogButtonSpec btn : canvas.submitButtons()) {
            if (btn == null || btn.actionId() == null || btn.actionId().isBlank()) continue;
            String label = plainText(btn.label());
            if (label.isBlank()) label = prettifyAction(btn.actionId());
            String dedupKey = label + "\0" + btn.actionId();
            if (seenButtons.add(dedupKey)) {
                buttons.add(new FormButton(label, btn.actionId()));
            }
        }

        // 3. Assemble non-button text draws into readable content lines
        String contentStr = assembleContent(texts, consumedTextIndices, title);

        // 4. Native inputs -> CustomForm (styled with CUSTOM_FORM_MARKER when Bedrock pack blueprint exists)
        List<DialogInputSpec> canvasInputs = canvas.inputs();
        if (!canvasInputs.isEmpty()) {
            List<FormInput> translatedInputs = new ArrayList<>(canvasInputs.size());
            for (DialogInputSpec spec : canvasInputs) {
                if (spec instanceof DialogInputSpec.TextInput ti) {
                    translatedInputs.add(new FormInput(ti.key(), "input", plainOrKey(ti.label(), ti.key()),
                        ti.initial() == null ? "" : ti.initial(), false, 0f, 0f, 0f, 0f, List.of(), List.of(), 0));
                } else if (spec instanceof DialogInputSpec.BooleanInput bi) {
                    translatedInputs.add(new FormInput(bi.key(), "toggle", plainOrKey(bi.label(), bi.key()),
                        "", bi.initial(), 0f, 0f, 0f, 0f, List.of(), List.of(), 0));
                } else if (spec instanceof DialogInputSpec.NumberRangeInput ni) {
                    float step = ni.step() != null && ni.step() > 0f ? ni.step() : 1f;
                    float init = ni.initial() != null ? ni.initial() : ni.start();
                    translatedInputs.add(new FormInput(ni.key(), "slider", plainOrKey(ni.label(), ni.key()),
                        "", false, ni.start(), ni.end(), step, init, List.of(), List.of(), 0));
                } else if (spec instanceof DialogInputSpec.SingleOptionInput si) {
                    List<String> labels = new ArrayList<>();
                    List<String> ids = new ArrayList<>();
                    int initIdx = 0;
                    for (int i = 0; i < si.entries().size(); i++) {
                        var opt = si.entries().get(i);
                        labels.add(plainOrKey(opt.display(), opt.id()));
                        ids.add(opt.id());
                        if (opt.initial()) initIdx = i;
                    }
                    translatedInputs.add(new FormInput(si.key(), "dropdown", plainOrKey(si.label(), si.key()),
                        "", false, 0f, 0f, 0f, 0f, labels, ids, initIdx));
                }
            }
            String submitAct = !buttons.isEmpty() ? buttons.get(0).action() : "close";
            String marker = blueprint != null ? BedrockMenuJsonGenerator.CUSTOM_FORM_MARKER : "";
            return new TranslatedForm(FormKind.CUSTOM, title, contentStr, buttons, translatedInputs, submitAct, "close",
                false, marker, menuId == null ? "" : menuId);
        }

        // 5. Confirmation dialog -> ModalForm
        if (canvas.dialogType() instanceof DialogTypeSpec.Confirmation conf) {
            String yesLabel = plainText(conf.yes().label());
            if (yesLabel.isBlank()) yesLabel = "Confirm";
            String noLabel = plainText(conf.no().label());
            if (noLabel.isBlank()) noLabel = "Cancel";
            List<FormButton> modalButtons = List.of(
                new FormButton(yesLabel, conf.yes().actionId()),
                new FormButton(noLabel, conf.no().actionId())
            );
            return new TranslatedForm(FormKind.MODAL, title, contentStr, modalButtons, List.of(),
                conf.yes().actionId(), conf.no().actionId(), false, "", menuId == null ? "" : menuId);
        }

        // 6. Standard menu -> Zero-Pack Fallback SimpleForm
        if (buttons.isEmpty()) {
            String imgType = isValidHttpsUrl(publicImageUrl) ? "url" : null;
            String imgData = isValidHttpsUrl(publicImageUrl) ? publicImageUrl.trim() : null;
            buttons.add(new FormButton("Close", "close", imgType, imgData));
        }
        return new TranslatedForm(FormKind.SIMPLE, title, contentStr, buttons, List.of(), null, "close",
            false, "", menuId == null ? "" : menuId);
    }

    private static String assembleContent(List<PixelCanvas.TextDraw> texts, Set<Integer> consumedTextIndices, String title) {
        StringBuilder content = new StringBuilder();
        int lastLineY = Integer.MIN_VALUE;
        for (int i = 0; i < texts.size(); i++) {
            if (consumedTextIndices.contains(i)) continue;
            PixelCanvas.TextDraw td = texts.get(i);
            String txt = td.text() == null ? "" : td.text().trim();
            if (txt.isEmpty()) continue;
            if (txt.equalsIgnoreCase(title) && content.isEmpty()) continue;
            if (lastLineY == Integer.MIN_VALUE) {
                content.append(txt);
            } else if (Math.abs(td.y() - lastLineY) <= 4) {
                content.append("  ").append(txt);
            } else {
                content.append('\n').append(txt);
            }
            lastLineY = td.y();
        }
        return content.toString().trim();
    }

    private static String resolveLiveSlotAction(BedrockMenuJsonGenerator.ButtonSlot slot,
                                                List<PixelCanvas.HitRegion> hits,
                                                List<DialogButtonSpec> submitButtons) {
        int cx = slot.x() + slot.w() / 2;
        int cy = slot.y() + slot.h() / 2;
        for (PixelCanvas.HitRegion hit : hits) {
            if (hit == null || hit.actionId() == null || hit.actionId().isBlank() || "noop".equalsIgnoreCase(hit.actionId())) continue;
            if (hit.x() == slot.x() && hit.y() == slot.y() && Math.max(8, hit.w()) == slot.w() && Math.max(8, hit.h()) == slot.h()) {
                return hit.actionId();
            }
        }
        for (PixelCanvas.HitRegion hit : hits) {
            if (hit == null || hit.actionId() == null || hit.actionId().isBlank() || "noop".equalsIgnoreCase(hit.actionId())) continue;
            if (cx >= hit.x() && cx < hit.x() + hit.w() && cy >= hit.y() && cy < hit.y() + hit.h()) {
                return hit.actionId();
            }
        }
        for (DialogButtonSpec btn : submitButtons) {
            if (btn == null || btn.actionId() == null || btn.actionId().isBlank()) continue;
            if (btn.actionId().equals(slot.actionId())) return btn.actionId();
        }
        return slot.actionId();
    }

    private static String findSlotIconSprite(List<PixelCanvas.SpriteDraw> spriteDraws, int sx, int sy, int sw, int sh) {
        if (spriteDraws == null || spriteDraws.isEmpty()) return null;
        for (PixelCanvas.SpriteDraw d : spriteDraws) {
            if (d == null || d.sprite() == null || d.sprite().id() == null) continue;
            String id = d.sprite().id();
            if (id.startsWith("hit_") || id.startsWith("wt_f_") || id.startsWith("wt_b_")
                    || id.startsWith("wt_s_") || id.startsWith("wt_r_") || id.startsWith("wb_")
                    || id.startsWith("px_") || id.startsWith("wt9_")) {
                continue;
            }
            if (d.x() >= sx - 2 && d.x() < sx + sw + 2 && d.y() >= sy - 2 && d.y() < sy + sh + 2) {
                return id;
            }
        }
        return null;
    }

    /** Sends {@code form} to {@code player} via Floodgate/Cumulus reflection (or active {@link TestBridge}). */
    public static boolean sendForm(Player player, TranslatedForm form,
                                   BiConsumer<String, Map<String, Object>> onResponse,
                                   Runnable onClosed) {
        if (player == null || form == null) return false;
        TestBridge tb = testBridge;
        if (tb != null) return tb.sendForm(player, form, onResponse, onClosed);
        ensureFloodgateReflection();
        if (getInstanceMethod == null || sendFormMethod == null) return false;
        try {
            Object api = getInstanceMethod.invoke(null);
            if (api == null) return false;
            Object cumulusForm = switch (form.kind()) {
                case SIMPLE -> buildSimpleForm(form, onResponse, onClosed);
                case MODAL -> buildModalForm(form, onResponse, onClosed);
                case CUSTOM -> buildCustomForm(form, onResponse, onClosed);
            };
            if (cumulusForm == null) return false;
            sendFormMethod.invoke(api, player.getUniqueId(), cumulusForm);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object buildSimpleForm(TranslatedForm form, BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) throws Exception {
        Class<?> cls = loadFloodgateClass("org.geysermc.cumulus.form.SimpleForm");
        Object builder = cls.getMethod("builder").invoke(null);
        invokeString(builder, "title", form.wireTitle());
        if (!form.content().isEmpty()) invokeString(builder, "content", form.content());
        for (FormButton btn : form.buttons()) {
            if (btn.hasImage()) {
                Object formImage = buildFormImage(btn.imageType(), btn.imageData());
                if (formImage != null && invokeButtonWithImage(builder, btn.label(), formImage)) {
                    continue;
                }
            }
            invokeString(builder, "button", btn.label());
        }
        attachValidHandler(builder, resp -> {
            try {
                Method clickedId = resp.getClass().getMethod("clickedButtonId");
                int idx = ((Number) clickedId.invoke(resp)).intValue();
                if (idx >= 0 && idx < form.buttons().size() && onResponse != null) {
                    onResponse.accept(form.buttons().get(idx).action(), Map.of());
                }
            } catch (Throwable ignored) {}
        });
        attachClosedHandler(builder, onClosed);
        return builder.getClass().getMethod("build").invoke(builder);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object buildFormImage(String imageType, String imageData) {
        if (imageType == null || imageData == null || imageData.isBlank()) return null;
        try {
            Class<?> fiCls = loadFloodgateClass("org.geysermc.cumulus.util.FormImage");
            Class<?> typeCls = loadFloodgateClass("org.geysermc.cumulus.util.FormImage$Type");
            Object enumVal = Enum.valueOf((Class<Enum>) typeCls, "url".equalsIgnoreCase(imageType) ? "URL" : "PATH");
            Method ofMethod = fiCls.getMethod("of", typeCls, String.class);
            return ofMethod.invoke(null, enumVal, imageData);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean invokeButtonWithImage(Object builder, String label, Object formImage) {
        try {
            for (Method m : builder.getClass().getMethods()) {
                if ("button".equals(m.getName()) && m.getParameterCount() == 2
                        && m.getParameterTypes()[0] == String.class
                        && m.getParameterTypes()[1].isInstance(formImage)) {
                    m.invoke(builder, label, formImage);
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static Object buildModalForm(TranslatedForm form, BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) throws Exception {
        Class<?> cls = loadFloodgateClass("org.geysermc.cumulus.form.ModalForm");
        Object builder = cls.getMethod("builder").invoke(null);
        invokeString(builder, "title", form.title());
        if (!form.content().isEmpty()) invokeString(builder, "content", form.content());
        String b1 = form.buttons().size() > 0 ? form.buttons().get(0).label() : "Confirm";
        String b2 = form.buttons().size() > 1 ? form.buttons().get(1).label() : "Cancel";
        invokeString(builder, "button1", b1);
        invokeString(builder, "button2", b2);
        attachValidHandler(builder, resp -> {
            try {
                Method clickedFirst = resp.getClass().getMethod("clickedFirst");
                boolean yes = Boolean.TRUE.equals(clickedFirst.invoke(resp));
                String act = yes ? form.submitAction() : form.cancelAction();
                if (act != null && onResponse != null) onResponse.accept(act, Map.of());
            } catch (Throwable ignored) {}
        });
        attachClosedHandler(builder, onClosed);
        return builder.getClass().getMethod("build").invoke(builder);
    }

    private static Object buildCustomForm(TranslatedForm form, BiConsumer<String, Map<String, Object>> onResponse, Runnable onClosed) throws Exception {
        Class<?> cls = loadFloodgateClass("org.geysermc.cumulus.form.CustomForm");
        Object builder = cls.getMethod("builder").invoke(null);
        invokeString(builder, "title", form.wireTitle());
        boolean hasContentLabel = !form.content().isEmpty();
        if (hasContentLabel) invokeString(builder, "label", form.content());
        for (FormInput in : form.inputs()) {
            switch (in.kind()) {
                case "input" -> builder.getClass().getMethod("input", String.class, String.class, String.class)
                    .invoke(builder, in.label(), "", in.initialText());
                case "toggle" -> builder.getClass().getMethod("toggle", String.class, boolean.class)
                    .invoke(builder, in.label(), in.initialBool());
                case "slider" -> builder.getClass().getMethod("slider", String.class, float.class, float.class, float.class, float.class)
                    .invoke(builder, in.label(), in.min(), in.max(), in.step(), in.initialFloat());
                case "dropdown" -> builder.getClass().getMethod("dropdown", String.class, List.class, int.class)
                    .invoke(builder, in.label(), in.options(), in.initialOptionIndex());
                default -> {}
            }
        }
        attachValidHandler(builder, resp -> {
            try {
                Map<String, Object> collected = new LinkedHashMap<>();
                int offset = hasContentLabel ? 1 : 0;
                for (int i = 0; i < form.inputs().size(); i++) {
                    FormInput in = form.inputs().get(i);
                    int idx = offset + i;
                    switch (in.kind()) {
                        case "input" -> {
                            Object val = resp.getClass().getMethod("asInput", int.class).invoke(resp, idx);
                            if (val != null) collected.put(in.key(), String.valueOf(val));
                        }
                        case "toggle" -> {
                            Object val = resp.getClass().getMethod("asToggle", int.class).invoke(resp, idx);
                            if (val != null) collected.put(in.key(), val);
                        }
                        case "slider" -> {
                            Object val = resp.getClass().getMethod("asSlider", int.class).invoke(resp, idx);
                            if (val != null) collected.put(in.key(), val);
                        }
                        case "dropdown" -> {
                            Object val = resp.getClass().getMethod("asDropdown", int.class).invoke(resp, idx);
                            if (val instanceof Number n) {
                                int oi = n.intValue();
                                String optId = (oi >= 0 && oi < in.optionIds().size()) ? in.optionIds().get(oi) : String.valueOf(oi);
                                collected.put(in.key(), optId);
                            }
                        }
                        default -> {}
                    }
                }
                if (onResponse != null) onResponse.accept(form.submitAction(), collected);
            } catch (Throwable ignored) {}
        });
        attachClosedHandler(builder, onClosed);
        return builder.getClass().getMethod("build").invoke(builder);
    }

    private static void invokeString(Object target, String method, String arg) throws Exception {
        target.getClass().getMethod(method, String.class).invoke(target, arg);
    }

    private static void attachValidHandler(Object builder, Consumer<Object> handler) throws Exception {
        for (Method m : builder.getClass().getMethods()) {
            if (!"validResultHandler".equals(m.getName()) || m.getParameterCount() != 1) continue;
            Class<?> param = m.getParameterTypes()[0];
            if (BiConsumer.class.isAssignableFrom(param)) {
                BiConsumer<Object, Object> bc = (f, r) -> handler.accept(r);
                m.invoke(builder, bc);
                return;
            }
            if (Consumer.class.isAssignableFrom(param)) {
                m.invoke(builder, handler);
                return;
            }
        }
    }

    private static void attachClosedHandler(Object builder, Runnable onClosed) throws Exception {
        if (onClosed == null) return;
        for (Method m : builder.getClass().getMethods()) {
            if (!"closedOrInvalidResultHandler".equals(m.getName()) || m.getParameterCount() != 1) continue;
            Class<?> param = m.getParameterTypes()[0];
            if (Runnable.class.isAssignableFrom(param)) {
                m.invoke(builder, onClosed);
                return;
            }
        }
    }

    private static String plainText(Component component) {
        if (component == null) return "";
        try {
            String s = PlainTextComponentSerializer.plainText().serialize(component);
            return s == null ? "" : s.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String plainOrKey(Component label, String key) {
        String p = plainText(label);
        return p.isEmpty() ? prettify(key) : p;
    }

    private static String prettify(String raw) {
        if (raw == null || raw.isBlank()) return "Menu";
        String[] parts = raw.replace('-', ' ').replace('_', ' ').trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) sb.append(p.substring(1));
        }
        return sb.isEmpty() ? raw : sb.toString();
    }

    private static String prettifyAction(String action) {
        if (action == null || action.isBlank()) return "Select";
        String first = action.split(";")[0].trim();
        int colon = first.indexOf(':');
        if (colon > 0 && colon < first.length() - 1) {
            String arg = first.substring(colon + 1).trim();
            if (!arg.isEmpty()) return prettify(arg);
        }
        return prettify(first);
    }
}
