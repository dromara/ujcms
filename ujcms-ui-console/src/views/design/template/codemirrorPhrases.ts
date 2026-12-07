import { EditorState, type Extension } from '@codemirror/state';

// CodeMirror 界面文字（折叠、查找替换、跳转到行、差异视图的折叠提示）随控制台语言翻译。
// 键为 CodeMirror 源码中的英文原文，值为 locales/*/file.json 中 codemirror.* 的键；“$” 由 CodeMirror 替换为数字。
const PHRASE_KEYS: Record<string, string> = {
  '$ unchanged lines': 'codemirror.unchangedLines',
  'Folded lines': 'codemirror.foldedLines',
  'Unfolded lines': 'codemirror.unfoldedLines',
  to: 'codemirror.to',
  'folded code': 'codemirror.foldedCode',
  unfold: 'codemirror.unfold',
  'Fold line': 'codemirror.foldLine',
  'Unfold line': 'codemirror.unfoldLine',
  'Go to line': 'codemirror.goToLine',
  go: 'codemirror.go',
  Find: 'codemirror.find',
  Replace: 'codemirror.replace',
  next: 'codemirror.next',
  previous: 'codemirror.previous',
  all: 'codemirror.all',
  'match case': 'codemirror.matchCase',
  regexp: 'codemirror.regexp',
  'by word': 'codemirror.byWord',
  replace: 'codemirror.replaceOne',
  'replace all': 'codemirror.replaceAll',
  close: 'codemirror.close',
  'current match': 'codemirror.currentMatch',
  'on line': 'codemirror.onLine',
  'replaced $ matches': 'codemirror.replacedMatches',
  'replaced match on line $': 'codemirror.replacedMatchOnLine',
  'Control character': 'codemirror.controlCharacter',
};

export const codemirrorPhrases = (t: (key: string) => string): Extension =>
  EditorState.phrases.of(Object.fromEntries(Object.entries(PHRASE_KEYS).map(([phrase, key]) => [phrase, t(key)])));
