import React, { useEffect, useRef } from 'react';
import { EditorState } from '@codemirror/state';
import { EditorView, keymap, lineNumbers, highlightActiveLine, highlightActiveLineGutter, hoverTooltip } from '@codemirror/view';
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands';
import { yaml as yamlLang } from '@codemirror/lang-yaml';
import { HighlightStyle, syntaxHighlighting, bracketMatching } from '@codemirror/language';
import { autocompletion, completionKeymap } from '@codemirror/autocomplete';
import { linter, lintGutter } from '@codemirror/lint';
import { tags } from '@lezer/highlight';
import { Copy, Download, RotateCcw, AlertCircle, CheckCircle2 } from 'lucide-react';
import { dialoguiCompletionSource, dialoguiHoverTooltip, lintDialogYaml } from '../engine/yamlLint';

interface YamlEditorProps {
  value: string;
  filename: string;
  parseError: string | null;
  isDirty: boolean;
  highlightRange?: { from: number; to: number } | null;
  onChange: (next: string) => void;
  onReset: () => void;
}

const obsidianTheme = EditorView.theme(
  {
    '&': {
      height: '100%',
      backgroundColor: '#0B0D12',
      color: '#E6ECF7',
      fontSize: '12.5px',
      fontFamily: '"JetBrains Mono", ui-monospace, SFMono-Regular, Menlo, monospace',
    },
    '.cm-content': {
      caretColor: '#4CC9F0',
      padding: '10px 0',
    },
    '.cm-cursor, .cm-dropCursor': {
      borderLeftColor: '#4CC9F0',
    },
    '&.cm-focused .cm-selectionBackground, .cm-selectionBackground, .cm-content ::selection': {
      backgroundColor: 'rgba(76, 201, 240, 0.22)',
    },
    '.cm-activeLine': {
      backgroundColor: 'rgba(24, 29, 41, 0.55)',
    },
    '.cm-activeLineGutter': {
      backgroundColor: '#141822',
      color: '#4CC9F0',
    },
    '.cm-gutters': {
      backgroundColor: '#0D1017',
      color: '#535D78',
      borderRight: '1px solid #1E2433',
    },
    '.cm-scroller': {
      overflow: 'auto',
    },
    '.cm-tooltip': {
      backgroundColor: '#141822',
      border: '1px solid #2F3952',
      borderRadius: '6px',
      color: '#E6ECF7',
      boxShadow: '0 8px 24px rgba(0, 0, 0, 0.55)',
    },
    '.cm-tooltip-autocomplete > ul > li[aria-selected]': {
      backgroundColor: '#252C3E',
      color: '#FFFFFF',
    },
    '.cm-dialogui-hover': {
      padding: '6px 9px',
      maxWidth: '280px',
      fontSize: '11.5px',
      lineHeight: '1.45',
    },
    '.cm-hover-title': {
      display: 'flex',
      alignItems: 'center',
      gap: '6px',
      marginBottom: '2px',
    },
    '.cm-hover-swatch': {
      display: 'inline-block',
      width: '10px',
      height: '10px',
      borderRadius: '2px',
      border: '1px solid rgba(255,255,255,0.25)',
    },
    '.cm-hover-desc': {
      color: '#A9B4CC',
    },
  },
  { dark: true }
);

const obsidianHighlight = HighlightStyle.define([
  { tag: tags.comment, color: '#616C88', fontStyle: 'italic' },
  { tag: tags.propertyName, color: '#8EE2FB' },
  { tag: tags.string, color: '#8CE8A8' },
  { tag: tags.number, color: '#E8A855' },
  { tag: tags.bool, color: '#B987F5' },
  { tag: tags.null, color: '#E06C75' },
  { tag: tags.keyword, color: '#4CC9F0' },
  { tag: tags.punctuation, color: '#7A86A6' },
]);

export const YamlEditor: React.FC<YamlEditorProps> = ({
  value,
  filename,
  parseError,
  isDirty,
  highlightRange,
  onChange,
  onReset,
}) => {
  const hostRef = useRef<HTMLDivElement>(null);
  const viewRef = useRef<EditorView | null>(null);
  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;

  useEffect(() => {
    if (!hostRef.current) return;
    const state = EditorState.create({
      doc: value,
      extensions: [
        lineNumbers(),
        lintGutter(),
        highlightActiveLine(),
        highlightActiveLineGutter(),
        history(),
        bracketMatching(),
        yamlLang(),
        autocompletion({ override: [dialoguiCompletionSource] }),
        hoverTooltip((view, pos) => dialoguiHoverTooltip(view, pos)),
        linter((view) => lintDialogYaml(view.state.doc.toString()), { delay: 250 }),
        obsidianTheme,
        syntaxHighlighting(obsidianHighlight),
        keymap.of([...completionKeymap, ...defaultKeymap, ...historyKeymap, indentWithTab]),
        EditorView.updateListener.of((update) => {
          if (update.docChanged) {
            onChangeRef.current(update.state.doc.toString());
          }
        }),
      ],
    });
    const view = new EditorView({ state, parent: hostRef.current });
    viewRef.current = view;
    return () => {
      view.destroy();
      viewRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const view = viewRef.current;
    if (!view) return;
    const current = view.state.doc.toString();
    if (current !== value) {
      const prevScrollTop = view.scrollDOM.scrollTop;
      const isMinorPatch = Math.abs(current.length - value.length) < 64 && current.slice(0, 24) === value.slice(0, 24);
      view.dispatch({
        changes: { from: 0, to: current.length, insert: value },
      });
      if (isMinorPatch) {
        view.scrollDOM.scrollTop = prevScrollTop;
      } else {
        view.scrollDOM.scrollTo(0, 0);
      }
    }
  }, [value]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view || !highlightRange) return;
    const docLen = view.state.doc.length;
    const from = Math.max(0, Math.min(docLen, highlightRange.from));
    const to = Math.max(from, Math.min(docLen, highlightRange.to));
    view.dispatch({
      selection: { anchor: from, head: to },
      effects: EditorView.scrollIntoView(from, { y: 'center' }),
    });
  }, [highlightRange]);

  const handleCopy = () => {
    navigator.clipboard?.writeText(value);
  };

  const handleDownload = () => {
    const blob = new Blob([value], { type: 'text/yaml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename.endsWith('.yml') ? filename : `${filename}.yml`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="editor-pane">
      <div className="pane-header">
        <div className="pane-title">
          <span className="pane-filename">{filename}</span>
          {isDirty && <span className="badge-dirty">MODIFIED</span>}
          {parseError ? (
            <span className="badge-status badge-err">
              <AlertCircle size={12} /> Error
            </span>
          ) : (
            <span className="badge-status badge-ok">
              <CheckCircle2 size={12} /> Valid
            </span>
          )}
        </div>
        <div className="pane-actions">
          <button type="button" className="icon-btn" title="Copy YAML" onClick={handleCopy}>
            <Copy size={13} />
          </button>
          <button type="button" className="icon-btn" title="Download .yml" onClick={handleDownload}>
            <Download size={13} />
          </button>
          {isDirty && (
            <button type="button" className="icon-btn" title="Reset to example default" onClick={onReset}>
              <RotateCcw size={13} />
            </button>
          )}
        </div>
      </div>

      <div ref={hostRef} className="editor-codemirror-host" />

      {parseError && (
        <div className="editor-error-bar">
          <AlertCircle size={14} className="shrink-0" />
          <span>{parseError}</span>
        </div>
      )}
    </div>
  );
};
