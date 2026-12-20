import { useEffect, useImperativeHandle, useId, useRef, useState, type Ref } from 'react';
import { EditorState, Prec, type Extension } from '@codemirror/state';
import { EditorView, keymap, placeholder } from '@codemirror/view';
import { defaultKeymap, history, historyKeymap, indentLess, indentMore } from '@codemirror/commands';
import { syntaxHighlighting } from '@codemirror/language';
import { autocompletion, closeBrackets, closeBracketsKeymap, completionKeymap } from '@codemirror/autocomplete';
import { sql } from '@codemirror/lang-sql';
import { forEachDiagnostic, lintKeymap, setDiagnostics, type Diagnostic } from '@codemirror/lint';
import { VisuallyHidden } from '@mantine/core';

import { codeHighlight as highlight, codeTheme as theme } from '../../ui/codeMirrorTheme.ts';

import type { SearchMark, SearchRange } from './api.ts';
import { completionSource, type CompletionData } from './completion.ts';
import { describeMarks, EDITOR_PLACEHOLDER } from './editorMarks.ts';
import classes from './QueryEditor.module.css';

const NO_MARKS: readonly SearchMark[] = [];

/** What the page can ask of the editor. */
export interface QueryEditorHandle {
  /** Focuses the editor with the cursor where it was. */
  focus: () => void;
  /** Focuses the editor with the cursor at the end of the text. */
  focusEnd: () => void;
  /** Selects a range and focuses the editor ("Show in query"). */
  select: (from: number, to: number) => void;
  /** Moves focus to the first problem, selecting it; false when there is none. */
  focusFirstProblem: () => boolean;
}

function diagnosticsOf(marks: readonly SearchMark[], length: number): Diagnostic[] {
  return marks.flatMap((m) => {
    const range = m.range;
    // A finding about the whole query has no place in the text to underline; the action line states it.
    if (!range) return [];
    return [diagnosticOf(m, range, length)];
  });
}

function diagnosticOf(m: SearchMark, range: SearchRange, length: number): Diagnostic {
  return {
    from: Math.min(range.from, length),
    to: Math.min(Math.max(range.to, range.from), length),
    severity: m.severity,
    message: m.message,
    actions: m.fixes.map((fix) => ({
      name: fix.label,
      apply: (view: EditorView) =>
        view.dispatch({ changes: fix.edits.map((e) => ({ from: e.from, to: e.to, insert: e.insert })) }),
    })),
  };
}

/**
 * The query editor of Message search (design 2.4): CodeMirror 6 with the SQL grammar for highlighting only;
 * completion is Rahdar's (`completion.ts`) and the problems are the plan's marks, underlined and fixable from the
 * editor. Mod-Enter runs, Mod-Shift-Enter tails, Mod-. stops.
 *
 * <p>Escape closes the completion list, then calls `onEscape` (the page folds the editor when a result exists),
 * and never discards text. After that Escape, Tab leaves the editor instead of indenting, and says so.
 * Folding hides the editor (`folded`) without unmounting it, so an edit is never lost.
 */
export function QueryEditor({
  value,
  onChange,
  onRun,
  onTail,
  onStop,
  onEscape,
  completion,
  marks = NO_MARKS,
  marksFor,
  folded = false,
  describedBy,
  label = 'Query',
  ref,
}: Readonly<{
  value: string;
  onChange: (next: string) => void;
  /** Mod+Enter. */
  onRun: () => void;
  /** Mod+Shift+Enter. */
  onTail: () => void;
  /** Mod+. */
  onStop: () => void;
  /** Escape with no completion list open. */
  onEscape: () => void;
  completion: CompletionData;
  /** The plan's marks, and the text they describe: marks of an older text are not drawn. */
  marks?: readonly SearchMark[];
  marksFor?: string;
  /** Hidden but kept, with its text, cursor and undo history. */
  folded?: boolean;
  /** The element that describes the query, such as its cost line. */
  describedBy?: string;
  label?: string;
  ref?: Ref<QueryEditorHandle>;
}>) {
  const labelId = useId();
  const host = useRef<HTMLDivElement>(null);
  const view = useRef<EditorView | null>(null);
  const escaped = useRef(false);
  const [announcement, setAnnouncement] = useState('');

  // The extensions are built once, so they close over these refs, which keep the latest callbacks.
  const latest = useRef({ value, onChange, onRun, onTail, onStop, onEscape, completion });
  latest.current = { value, onChange, onRun, onTail, onStop, onEscape, completion };

  useImperativeHandle(ref, () => ({
    focus: () => view.current?.focus(),
    focusEnd: () => {
      const editor = view.current;
      if (!editor) return;
      editor.dispatch({ selection: { anchor: editor.state.doc.length }, scrollIntoView: true });
      editor.focus();
    },
    select: (from, to) => {
      const editor = view.current;
      if (!editor) return;
      const length = editor.state.doc.length;
      editor.dispatch({
        selection: { anchor: Math.min(from, length), head: Math.min(to, length) },
        scrollIntoView: true,
      });
      editor.focus();
    },
    focusFirstProblem: () => {
      const editor = view.current;
      if (!editor) return false;
      let first: { from: number; to: number } | null = null;
      forEachDiagnostic(editor.state, (d, from, to) => {
        if (d.severity === 'error' && (!first || from < first.from)) first = { from, to };
      });
      const at = first as { from: number; to: number } | null;
      if (!at) return false;
      editor.dispatch({ selection: { anchor: at.from, head: at.to }, scrollIntoView: true });
      editor.focus();
      return true;
    },
  }));

  useEffect(() => {
    if (!host.current) return;
    const key = (name: string, run: () => void) => ({
      key: name,
      preventDefault: true,
      run: () => {
        run();
        return true;
      },
    });
    const extensions: Extension[] = [
      history(),
      // Above the default keymap: Enter alone inserts a newline, and the run keys must not be swallowed.
      Prec.high(
        keymap.of([
          key('Mod-Shift-Enter', () => latest.current.onTail()),
          key('Mod-Enter', () => latest.current.onRun()),
          // Stopping is a key of its own, never Escape: Escape is how an operator leaves the editor, and
          // leaving it must never stop a search that is reading brokers.
          key('Mod-.', () => latest.current.onStop()),
          {
            // After Escape, Tab is not an indent: it leaves.
            key: 'Tab',
            run: (v) => (escaped.current ? false : indentMore(v)),
          },
          { key: 'Shift-Tab', run: (v) => (escaped.current ? false : indentLess(v)) },
        ]),
      ),
      // In this order Escape closes the completion list first, and only then reaches the page.
      keymap.of([
        ...closeBracketsKeymap,
        ...completionKeymap,
        ...defaultKeymap,
        ...historyKeymap,
        // F8 and Shift-F8 step through the problems.
        ...lintKeymap,
        {
          key: 'Escape',
          run: () => {
            escaped.current = true;
            setAnnouncement('Tab now moves focus out of the editor');
            latest.current.onEscape();
            return true;
          },
        },
      ]),
      EditorView.domEventHandlers({
        keydown: (event) => {
          if (event.key !== 'Escape' && event.key !== 'Tab' && event.key !== 'Shift') escaped.current = false;
          return false;
        },
        blur: () => {
          escaped.current = false;
          return false;
        },
      }),
      closeBrackets(),
      // Highlighting only: completion and lint are Rahdar's sources.
      sql({ upperCaseKeywords: true }),
      syntaxHighlighting(highlight),
      // Eight rows fit the list's height, so it is never a scroll region a keyboard cannot reach; typing narrows it.
      autocompletion({ override: [completionSource(() => latest.current.completion)], maxRenderedOptions: 8 }),
      placeholder(EDITOR_PLACEHOLDER),
      EditorView.lineWrapping,
      // A contenteditable cannot be reached by a <label for>, so the visible-to-assistive-tech label names it.
      EditorView.contentAttributes.of({
        'aria-labelledby': labelId,
        ...(describedBy ? { 'aria-describedby': describedBy } : {}),
        role: 'textbox',
        'aria-multiline': 'true',
        // The editor scrolls inside itself, and a scroll area must be reachable by keyboard.
        tabindex: '0',
      }),
      theme,
      EditorView.updateListener.of((update) => {
        if (update.docChanged) latest.current.onChange(update.state.doc.toString());
      }),
    ];
    const editor = new EditorView({
      state: EditorState.create({ doc: latest.current.value, extensions }),
      parent: host.current,
    });
    view.current = editor;
    return () => {
      editor.destroy();
      view.current = null;
    };
    // Built once for the editor's lifetime; later value changes are synced by the effect below.
  }, [labelId, describedBy]);

  // An external change (an example, a restored link, a click on the scope bar) is pushed in. A change the editor
  // made is already in the document, and replacing it would move the cursor mid-typing.
  useEffect(() => {
    const editor = view.current;
    if (!editor) return;
    const current = editor.state.doc.toString();
    if (current !== value) editor.dispatch({ changes: { from: 0, to: current.length, insert: value } });
  }, [value]);

  // The plan's marks, drawn only while they describe the text on screen.
  useEffect(() => {
    const editor = view.current;
    if (!editor) return;
    const text = editor.state.doc.toString();
    const current = marksFor === undefined || marksFor === text ? marks : [];
    editor.dispatch(setDiagnostics(editor.state, diagnosticsOf(current, text.length)));
    if (current === marks) setAnnouncement(describeMarks(text, current));
  }, [marks, marksFor, value]);

  return (
    <div className={classes.editor} hidden={folded}>
      <label id={labelId} className={classes.label}>
        {label}
      </label>
      <div ref={host} className={classes.host} />
      <VisuallyHidden role="status" aria-live="polite">
        {announcement}
      </VisuallyHidden>
    </div>
  );
}
