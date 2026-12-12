import { describe, expect, it } from 'vitest'
import { createEditorDraft, editEditorUnit, loadTxtEditorBodies, redoEditorDraft, txtEditorSaveInput, undoEditorDraft } from './editor-draft'
import { createEpubEditorDraft, editEpubDocument, moveEpubTocEntry, redoEpubEditorDraft, undoEpubEditorDraft } from './epub-editor-draft'
import { restoreEpubDraft, restoreTxtDraft, serializeEpubDraft, serializeTxtDraft, epubPayloadSchema, txtPayloadSchema } from './local-draft-payload'
import { draftKey } from './local-draft-store'

describe('local draft payload', () => {
  it('restores TXT from an older local draft without history', () => {
    const baseline = createEditorDraft([{ id: 'a', title: 'A', content: 'original' }, { id: 'b', title: 'B', content: 'unchanged' }])
    const changed = editEditorUnit(baseline, 'a', { content: 'new text' })
    const data = serializeTxtDraft({ ...changed, units: [...changed.units].reverse(), activeUnitId: 'missing', undoStack: [] })
    expect(data.units[0]?.content).toBeUndefined()
    expect(txtPayloadSchema.safeParse(data).success).toBe(true)
    const restored = restoreTxtDraft(baseline, data)!
    expect(restored.units.map((item) => item.content)).toEqual(['unchanged', 'new text'])
    expect(restored.activeUnitId).toBe('b')
    expect(restored.undoStack).toEqual([])
  })

  it('round-trips both TXT stacks and retains redo at the original text', () => {
    const base = createEditorDraft([{ id: 'a', title: 'A', content: 'original' }])
    const changed = editEditorUnit(editEditorUnit(base, 'a', { title: 'B' }), 'a', { content: 'edited' })
    const undone = undoEditorDraft(changed)
    const reopen = (draft: typeof base) => restoreTxtDraft(base, txtPayloadSchema.parse(serializeTxtDraft(draft)))!
    const restored = reopen(undone)
    expect(restored.units[0]).toMatchObject({ title: 'B', content: 'original' })
    expect(redoEditorDraft(restored).units[0]?.content).toBe('edited')
    const atBaseline = reopen(undoEditorDraft(restored))
    expect(atBaseline.units[0]).toMatchObject({ title: 'A', content: 'original' })
    expect(redoEditorDraft(atBaseline).units[0]?.title).toBe('B')
  })

  it('restores EPUB changed documents, directory and spine from an older draft without history', () => {
    const baseline = createEpubEditorDraft({ documents: [{ href: 'a', content: '<p>old</p>' }, { href: 'b', content: '<p>b</p>' }], tocEntries: [{ href: 'a', title: 'A', level: 1 }, { href: 'b', title: 'B', level: 1 }], spineOrder: ['a', 'b'] })
    const changed = moveEpubTocEntry(editEpubDocument(baseline, 'a', '<p>new</p>'), 0, 1)
    const payload = { documents: changed.documents.filter((item) => item.changed), tocEntries: changed.tocEntries, spineOrder: ['b', 'a'], view: 'files' as const, activeHref: 'a', activeTocIndex: 0 }
    expect(epubPayloadSchema.safeParse(payload).success).toBe(true)
    const restored = restoreEpubDraft(baseline, payload)!
    expect(restored.documents.map((item) => item.content)).toEqual(['<p>new</p>', '<p>b</p>'])
    expect(restored.tocEntries[0]?.title).toBe('B')
    expect(restored.spineOrder).toEqual(['b', 'a'])
    expect(restored.undoStack).toEqual([])
    expect(restoreEpubDraft(baseline, { ...payload, spineOrder: ['a', 'a'] })).toBeNull()
  })

  it('round-trips EPUB text and directory history without copying unchanged XHTML', () => {
    const base = createEpubEditorDraft({ documents: [{ href: 'a', content: '<p>old</p>' }, { href: 'b', content: '<p>unchanged</p>' }], tocEntries: [{ href: 'a', title: 'A', level: 1 }, { href: 'b', title: 'B', level: 1 }], spineOrder: ['a', 'b'] })
    const changed = moveEpubTocEntry(editEpubDocument(base, 'a', '<p>new</p>'), 0, 1)
    const payload = serializeEpubDraft(undoEpubEditorDraft(changed), { view: 'toc', activeTocIndex: 0, activeHref: 'a' })
    expect(JSON.stringify(payload)).not.toContain('<p>unchanged</p>')
    const restored = restoreEpubDraft(base, epubPayloadSchema.parse(payload))!
    expect(restored.documents[0]?.content).toBe('<p>new</p>')
    expect(undoEpubEditorDraft(restored).documents[0]?.content).toBe('<p>old</p>')
    expect(redoEpubEditorDraft(restored).tocEntries[0]?.title).toBe('B')
  })

  it('restores a rechaptered TXT draft with unloaded derived bodies and saves only subsequent overrides', () => {
    const baseline = createEditorDraft([{ id: 'a', title: 'A', content: '', unloaded: true }])
    const step = { id: 'b6f174d9-4add-4f4d-8a30-d99a6166f256', chapters: [{ id: 'a', title: 'A', level: 1 }], patterns: null, singleTitle: 'New', excludedIds: [] }
    const id = `${step.id}-0`
    const draft = { ...baseline, rechapterSteps: [step], activeUnitId: id,
      units: [{ id, title: 'New', level: 0, content: '', derived: true, unloaded: true, contentLength: 3, wordCount: 1 }],
    }
    const parsed = txtPayloadSchema.parse(serializeTxtDraft(draft))
    const restored = restoreTxtDraft(baseline, parsed)!
    expect(restored.activeUnitId).toBe(id)
    expect(restored.units[0]).toMatchObject({ derived: true, unloaded: true })
    const opened = loadTxtEditorBodies(restored, [{ id, content: 'abc' }])
    expect(txtEditorSaveInput(opened, 'base')).toMatchObject({ rechapterSteps: [step], chapters: [{ id, title: 'New', level: 0 }] })
    expect(txtEditorSaveInput(opened, 'base').chapters[0]).not.toHaveProperty('content')
    const edited = editEditorUnit(opened, id, { content: '' })
    expect(txtEditorSaveInput(edited, 'base').chapters[0]).toMatchObject({ id, content: '' })
  })

  it('distinguishes account, content, format and shared version target', () => {
    const target = { libraryId: 'l', libraryBookId: 'w', versionLinkId: 'v' }
    expect(new Set([draftKey('u', 'b', 'txt'), draftKey('v', 'b', 'txt'), draftKey('u', 'c', 'txt'), draftKey('u', 'b', 'epub'), draftKey('u', 'b', 'txt', target), draftKey('u', 'b', 'txt', { ...target, versionLinkId: 'v2' })]).size).toBe(6)
  })
})
