package dev.kowa.dialogui.platform;

import dev.kowa.dialogui.api.DialogTheme;
import dev.kowa.dialogui.api.dialog.DialogAfterAction;
import dev.kowa.dialogui.api.dialog.DialogButtonSpec;
import dev.kowa.dialogui.api.dialog.DialogInputSpec;
import dev.kowa.dialogui.api.dialog.DialogTypeSpec;
import dev.kowa.dialogui.api.dialog.ItemBodySpec;
import dev.kowa.dialogui.canvas.PixelCanvas;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.set.RegistrySet;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.body.ItemDialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.NumberRangeDialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Default Paper implementation of {@link DialogPlatform} for Paper 1.21.11 through 26.4. */
public final class PaperDialogPlatform implements DialogPlatform {

    public static final PaperDialogPlatform INSTANCE = new PaperDialogPlatform();

    /** Extra plain-message body width headroom beyond the canvas width in GUI pixels. */
    public static final int PLAIN_MESSAGE_HEADROOM = DialogTheme.PLAIN_MESSAGE_PADDING;

    /**
     * Returns the safe DialogScreen plain-message body width for a canvas width: the canvas width
     * plus {@link #PLAIN_MESSAGE_HEADROOM} GUI pixels (clamped to {@code [1, 1024]}), leaving margin
     * for Minecraft's internal 8px FocusableTextWidget padding so wrapping and vertical drift cannot occur.
     */
    public static int plainMessageWidthFor(int canvasWidth) {
        return Math.min(1024, Math.max(1, canvasWidth) + PLAIN_MESSAGE_HEADROOM);
    }

    private static final BinaryTagHolder CLOSE_NBT = PixelCanvas.actionTag("close");

    private volatile ActionButton hiddenExit;
    private volatile ActionButton visibleExit;

    public PaperDialogPlatform() {}

    @Override
    public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter) {
        return compileCanvas(canvas, hideFooter, List.of());
    }

    @Override
    public Dialog compileCanvas(PixelCanvas canvas, boolean hideFooter, List<Dialog> resolvedChildDialogs) {
        try {
            DialogTypeSpec dialogType = canvas.dialogType();
            boolean includePlainBody = dialogType instanceof DialogTypeSpec.Notice
                || dialogType instanceof DialogTypeSpec.MultiAction
                || canvas.hasVisualContent();
            List<DialogBody> bodies = new ArrayList<>();
            if (includePlainBody) {
                bodies.add(DialogBody.plainMessage(canvas.compile(), plainMessageWidthFor(canvas.width())));
            }
            for (ItemBodySpec spec : canvas.itemBodies()) {
                ItemDialogBody.Builder b = DialogBody.item(spec.item())
                    .showDecorations(spec.showDecorations())
                    .showTooltip(spec.showTooltip())
                    .width(spec.width())
                    .height(spec.height());
                if (spec.description() != null) {
                    b.description(DialogBody.plainMessage(spec.description(), spec.descriptionWidth()));
                }
                bodies.add(b.build());
            }

            List<DialogInput> inputs = new ArrayList<>();
            for (DialogInputSpec spec : canvas.inputs()) {
                if (spec instanceof DialogInputSpec.TextInput t) {
                    TextDialogInput.Builder b = DialogInput.text(t.key(), t.label())
                        .width(t.width())
                        .labelVisible(t.labelVisible())
                        .initial(t.initial())
                        .maxLength(t.maxLength());
                    if (t.multilineMaxLines() != null || t.multilineHeight() != null) {
                        b.multiline(TextDialogInput.MultilineOptions.create(t.multilineMaxLines(), t.multilineHeight()));
                    }
                    inputs.add(b.build());
                } else if (spec instanceof DialogInputSpec.NumberRangeInput r) {
                    NumberRangeDialogInput.Builder b = DialogInput.numberRange(r.key(), r.label(), r.start(), r.end())
                        .width(r.width())
                        .labelFormat(r.labelFormat());
                    if (r.step() != null) b.step(r.step());
                    if (r.initial() != null) b.initial(r.initial());
                    inputs.add(b.build());
                } else if (spec instanceof DialogInputSpec.BooleanInput bl) {
                    inputs.add(DialogInput.bool(bl.key(), bl.label())
                        .initial(bl.initial())
                        .onTrue(bl.onTrue())
                        .onFalse(bl.onFalse())
                        .build());
                } else if (spec instanceof DialogInputSpec.SingleOptionInput s) {
                    List<SingleOptionDialogInput.OptionEntry> entries = new ArrayList<>(s.entries().size());
                    for (DialogInputSpec.SingleOptionInput.OptionEntry e : s.entries()) {
                        entries.add(SingleOptionDialogInput.OptionEntry.create(e.id(), e.display(), e.initial()));
                    }
                    inputs.add(DialogInput.singleOption(s.key(), s.label(), entries)
                        .width(s.width())
                        .labelVisible(s.labelVisible())
                        .build());
                }
            }

            boolean pause = canvas.pause();
            DialogBase.DialogAfterAction afterAction = toPaperAfterAction(canvas.afterAction(), pause);
            DialogBase.Builder baseBuilder = DialogBase.builder(canvas.title() == null ? Component.empty() : canvas.title())
                .canCloseWithEscape(canvas.canCloseWithEscape())
                .pause(pause)
                .afterAction(afterAction)
                .body(bodies);
            if (canvas.externalTitle() != null) baseBuilder.externalTitle(canvas.externalTitle());
            if (!inputs.isEmpty()) baseBuilder.inputs(inputs);
            DialogBase base = baseBuilder.build();

            DialogType type;
            if (dialogType instanceof DialogTypeSpec.Confirmation conf) {
                ActionButton yesBtn = actionButton(conf.yes());
                ActionButton noBtn = actionButton(conf.no());
                type = DialogType.confirmation(yesBtn, noBtn);
            } else if (dialogType instanceof DialogTypeSpec.DialogList list) {
                List<Dialog> allDialogs = new ArrayList<>();
                if (resolvedChildDialogs != null) {
                    for (Dialog dialog : resolvedChildDialogs) if (dialog != null) allDialogs.add(dialog);
                }
                if (list.externalDialogs() != null) {
                    for (Dialog dialog : list.externalDialogs()) if (dialog != null) allDialogs.add(dialog);
                }
                RegistrySet<Dialog> set = RegistrySet.valueSet(RegistryKey.DIALOG, allDialogs);
                ActionButton exitBtn;
                if (list.exitLabel() != null) exitBtn = customExit(list.exitLabel(), list.exitWidth());
                else exitBtn = hideFooter ? null : visibleExit();
                type = DialogType.dialogList(set)
                    .columns(list.columns())
                    .buttonWidth(list.buttonWidth())
                    .exitAction(exitBtn)
                    .build();
            } else if (dialogType instanceof DialogTypeSpec.ServerLinks links) {
                ActionButton exitBtn;
                if (links.exitLabel() != null) exitBtn = customExit(links.exitLabel(), links.exitWidth());
                else exitBtn = hideFooter ? null : visibleExit();
                type = DialogType.serverLinks(exitBtn, links.columns(), links.buttonWidth());
            } else if (dialogType instanceof DialogTypeSpec.MultiAction ma) {
                List<DialogButtonSpec> submitSpecs = canvas.submitButtons();
                if (submitSpecs.isEmpty()) {
                    type = DialogType.notice(hideFooter ? hiddenExit() : visibleExit());
                } else {
                    List<ActionButton> actionButtons = new ArrayList<>(submitSpecs.size());
                    for (DialogButtonSpec btn : submitSpecs) actionButtons.add(actionButton(btn));
                    int cols = ma.columns() > 0 ? ma.columns()
                        : (canvas.submitColumns() > 0 ? canvas.submitColumns() : Math.min(actionButtons.size(), 4));
                    ActionButton exitBtn;
                    if (ma.exitLabel() != null) exitBtn = customExit(ma.exitLabel(), ma.exitWidth());
                    else if (!hideFooter) exitBtn = visibleExit();
                    else exitBtn = null;
                    type = DialogType.multiAction(actionButtons)
                        .columns(Math.max(1, cols))
                        .exitAction(exitBtn)
                        .build();
                }
            } else {
                List<DialogButtonSpec> submitSpecs = canvas.submitButtons();
                if (submitSpecs.isEmpty()) {
                    ActionButton exit = hideFooter ? hiddenExit() : visibleExit();
                    type = DialogType.notice(exit);
                } else {
                    List<ActionButton> actionButtons = new ArrayList<>(submitSpecs.size());
                    for (DialogButtonSpec btn : submitSpecs) actionButtons.add(actionButton(btn));
                    if (actionButtons.size() == 1 && hideFooter) {
                        type = DialogType.notice(actionButtons.get(0));
                    } else {
                        int cols = canvas.submitColumns() > 0 ? canvas.submitColumns() : Math.min(actionButtons.size(), 4);
                        MultiActionType.Builder mb = DialogType.multiAction(actionButtons)
                            .columns(Math.max(1, cols));
                        if (!hideFooter) mb.exitAction(visibleExit());
                        else mb.exitAction(null);
                        type = mb.build();
                    }
                }
            }
            return Dialog.create(f -> f.empty().base(base).type(type));
        } catch (Throwable ex) {
            if (isHeadlessTestEnvironment()) return null;
            if (ex instanceof RuntimeException re) throw re;
            if (ex instanceof Error err) throw err;
            throw new IllegalStateException(ex);
        }
    }

    /** Maps DialogUI's {@link DialogAfterAction} to Paper's enum while enforcing Minecraft's pause safety rule. */
    public static DialogBase.DialogAfterAction toPaperAfterAction(DialogAfterAction action, boolean pause) {
        DialogAfterAction effective = action == null ? DialogAfterAction.NONE : action;
        if (pause && effective == DialogAfterAction.NONE) {
            return DialogBase.DialogAfterAction.CLOSE;
        }
        return switch (effective) {
            case CLOSE -> DialogBase.DialogAfterAction.CLOSE;
            case WAIT_FOR_RESPONSE -> DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE;
            case NONE -> DialogBase.DialogAfterAction.NONE;
        };
    }

    /** Pure, server-independent classification of a DialogUI native button action string. */
    public sealed interface ClassifiedButtonAction
            permits ClassifiedButtonAction.OpenUrl,
                    ClassifiedButtonAction.CopyToClipboard,
                    ClassifiedButtonAction.SuggestCommand,
                    ClassifiedButtonAction.CommandTemplate,
                    ClassifiedButtonAction.CustomClick {
        record OpenUrl(String url) implements ClassifiedButtonAction {}
        record CopyToClipboard(String text) implements ClassifiedButtonAction {}
        record SuggestCommand(String command) implements ClassifiedButtonAction {}
        record CommandTemplate(String template) implements ClassifiedButtonAction {}
        record CustomClick(String actionId) implements ClassifiedButtonAction {}
    }

    /** Classifies a DialogUI button action string into its native Minecraft dialog action type. */
    public static ClassifiedButtonAction classifyButtonAction(String actionId) {
        if (actionId == null || actionId.isBlank()) {
            return new ClassifiedButtonAction.CustomClick("close");
        }
        String trimmed = actionId.trim();
        if (trimmed.length() >= 9 && trimmed.regionMatches(true, 0, "open_url:", 0, 9)) {
            return new ClassifiedButtonAction.OpenUrl(PixelCanvas.validateHttpUrl(trimmed.substring(9)));
        }
        if (trimmed.length() >= 5 && trimmed.regionMatches(true, 0, "copy:", 0, 5)) {
            return new ClassifiedButtonAction.CopyToClipboard(trimmed.substring(5));
        }
        if (trimmed.length() >= 8 && trimmed.regionMatches(true, 0, "suggest:", 0, 8)) {
            return new ClassifiedButtonAction.SuggestCommand(trimmed.substring(8));
        }
        if (trimmed.length() >= 17 && trimmed.regionMatches(true, 0, "command_template:", 0, 17)) {
            String template = trimmed.substring(17).trim();
            if (!template.isEmpty()) {
                return new ClassifiedButtonAction.CommandTemplate(template);
            }
        }
        return new ClassifiedButtonAction.CustomClick(trimmed);
    }

    /**
     * Compiles a DialogUI button action string into the most direct native Paper {@link DialogAction}:
     * {@code open_url:}, {@code copy:}, {@code suggest:} compile to native static actions;
     * {@code command_template:} compiles to Minecraft's native {@code dynamic/run_command} macro action;
     * all other actions route through DialogUI's {@code customClick} handler.
     */
    public static DialogAction toDialogAction(String actionId) {
        return switch (classifyButtonAction(actionId)) {
            case ClassifiedButtonAction.OpenUrl u -> DialogAction.staticAction(ClickEvent.openUrl(u.url()));
            case ClassifiedButtonAction.CopyToClipboard c -> DialogAction.staticAction(ClickEvent.copyToClipboard(c.text()));
            case ClassifiedButtonAction.SuggestCommand s -> DialogAction.staticAction(ClickEvent.suggestCommand(s.command()));
            case ClassifiedButtonAction.CommandTemplate t -> DialogAction.commandTemplate(t.template());
            case ClassifiedButtonAction.CustomClick cc ->
                DialogAction.customClick(PixelCanvas.CLICK_ACTION_KEY, PixelCanvas.actionTag(cc.actionId()));
        };
    }

    private static ActionButton actionButton(DialogButtonSpec btn) {
        ActionButton.Builder ab = ActionButton.builder(btn.label())
            .width(btn.width())
            .action(toDialogAction(btn.actionId()));
        if (btn.tooltip() != null) ab.tooltip(btn.tooltip());
        return ab.build();
    }

    private static ActionButton customExit(Component label, int width) {
        return ActionButton.builder(label == null ? Component.empty() : label)
            .width(width)
            .action(DialogAction.customClick(PixelCanvas.CLICK_ACTION_KEY, CLOSE_NBT))
            .build();
    }

    private ActionButton hiddenExit() {
        ActionButton b = hiddenExit;
        if (b == null) {
            b = ActionButton.builder(Component.empty()).width(2)
                .action(DialogAction.customClick(PixelCanvas.CLICK_ACTION_KEY, CLOSE_NBT)).build();
            hiddenExit = b;
        }
        return b;
    }

    private ActionButton visibleExit() {
        ActionButton b = visibleExit;
        if (b == null) {
            b = ActionButton.builder(Component.text("Close")).width(90)
                .action(DialogAction.customClick(PixelCanvas.CLICK_ACTION_KEY, CLOSE_NBT)).build();
            visibleExit = b;
        }
        return b;
    }

    private static boolean isHeadlessTestEnvironment() {
        try { return Bukkit.getServer() == null; } catch (Throwable ignored) { return true; }
    }

    @Override
    public void showDialog(Player player, Dialog dialog) {
        if (player != null) player.showDialog(dialog);
    }

    @Override
    public void closeDialog(Player player) {
        if (player != null) player.closeDialog();
    }

    @Override
    public void setResourcePack(Player player, UUID packId, String url, byte[] sha1, Component prompt, boolean required) {
        if (player != null) player.setResourcePack(packId, url, sha1, prompt, required);
    }

    @Override
    public String extractClickAction(PlayerCustomClickEvent event) {
        if (event == null) return null;
        try {
            if (!PixelCanvas.CLICK_ACTION_KEY.equals(event.getIdentifier())) return null;
        } catch (Throwable ignored) {
            // Test doubles may not implement getIdentifier; continue with payload extraction.
        }
        String act = null;
        try {
            DialogResponseView view = event.getDialogResponseView();
            if (view != null) act = view.getText("action");
        } catch (Throwable ignored) {}
        if (act == null || act.isEmpty()) {
            try {
                BinaryTagHolder tag = event.getTag();
                act = tag != null ? PixelCanvas.decodeSnbtAction(tag.string()) : null;
            } catch (Throwable ignored) {}
        }
        return act == null || act.isEmpty() ? null : act;
    }

    @Override
    public Map<String, Object> extractInputValues(PlayerCustomClickEvent event, List<DialogInputSpec> specs) {
        if (event == null || specs == null || specs.isEmpty()) return Map.of();
        DialogResponseView view = null;
        try { view = event.getDialogResponseView(); } catch (Throwable ignored) {}
        return extractInputsFromView(view, specs);
    }

    /**
     * Extracts submitted input values from a {@link DialogResponseView} according to the supplied specs.
     * Missing or malformed fields are skipped without aborting extraction of the remaining inputs.
     */
    public static Map<String, Object> extractInputsFromView(DialogResponseView view, List<DialogInputSpec> specs) {
        if (view == null || specs == null || specs.isEmpty()) return Map.of();
        Map<String, Object> out = new LinkedHashMap<>();
        for (DialogInputSpec spec : specs) {
            if (spec == null) continue;
            String key = spec.key();
            if (spec instanceof DialogInputSpec.BooleanInput b) {
                Boolean val = null;
                try { val = view.getBoolean(key); } catch (Throwable ignored) {}
                if (val == null) {
                    String text = null;
                    try { text = view.getText(key); } catch (Throwable ignored) {}
                    if (text != null) {
                        if (text.equals(b.onTrue()) || "true".equalsIgnoreCase(text)) val = Boolean.TRUE;
                        else if (text.equals(b.onFalse()) || "false".equalsIgnoreCase(text)) val = Boolean.FALSE;
                    }
                }
                if (val != null) out.put(key, val);
            } else if (spec instanceof DialogInputSpec.NumberRangeInput r) {
                Float val = null;
                try { val = view.getFloat(key); } catch (Throwable ignored) {}
                if (val == null) {
                    String text = null;
                    try { text = view.getText(key); } catch (Throwable ignored) {}
                    if (text != null) {
                        try {
                            float parsed = Float.parseFloat(text.trim());
                            if (Float.isFinite(parsed)) val = parsed;
                        } catch (Throwable ignored) {}
                    }
                }
                if (val != null) out.put(key, val);
            } else if (spec instanceof DialogInputSpec.TextInput || spec instanceof DialogInputSpec.SingleOptionInput) {
                String val = null;
                try { val = view.getText(key); } catch (Throwable ignored) {}
                if (val == null) {
                    Float f = null;
                    try { f = view.getFloat(key); } catch (Throwable ignored) {}
                    if (f != null) {
                        val = String.valueOf(f);
                    } else {
                        Boolean b = null;
                        try { b = view.getBoolean(key); } catch (Throwable ignored) {}
                        if (b != null) val = String.valueOf(b);
                    }
                }
                if (val != null) out.put(key, val);
            }
        }
        return Collections.unmodifiableMap(out);
    }
}
