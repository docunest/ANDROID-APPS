/* Kūnas content: names, what is in each layer, learning order, doctor cases. Voice lines: .tools/voice.json */
window.KUNAS = {
  names: {
    smegenys: 'Smegenys', sirdis: 'Širdis', plauciai: 'Plaučiai', kepenys: 'Kepenys', skrandis: 'Skrandis',
    plonoji: 'Plonoji žarna', storoji: 'Storoji žarna', inkstai: 'Inkstai', pusle: 'Šlapimo pūslė', bluznis: 'Blužnis',
    kasa: 'Kasa', tulzis: 'Tulžies pūslė', trachea: 'Trachėja', stemple: 'Stemplė',
    kaukole: 'Kaukolė', sonkauliai: 'Šonkauliai', stuburas: 'Stuburas', dubuo: 'Dubuo', slaunikaulis: 'Šlaunikaulis',
    zastikaulis: 'Žastikaulis', plastaka: 'Plaštaka', peda: 'Pėda', bicepsas: 'Bicepsas', krutine: 'Krūtinės raumenys',
    pilvas: 'Pilvo raumenys', ketur: 'Šlaunies raumenys', blauzda: 'Blauzdos raumenys'
  },
  // back to front, as they lie in the body (the heart is shown whole, in front of the lungs' edges)
  organs: ['inkstai', 'stemple', 'trachea', 'bluznis', 'kasa', 'plauciai', 'sirdis', 'skrandis', 'tulzis', 'kepenys', 'storoji', 'plonoji', 'pusle', 'smegenys'],
  layers: {
    oda: { base: 'skin', parts: [] },
    raumenys: { base: 'muscles', parts: ['bicepsas', 'krutine', 'pilvas', 'ketur', 'blauzda'] },
    kaulai: { base: 'bones', parts: ['kaukole', 'stuburas', 'sonkauliai', 'dubuo', 'zastikaulis', 'plastaka', 'slaunikaulis', 'peda'] },
    kraujas: { base: 'vessels', parts: ['sirdis'] },
    organai: { base: null, parts: null }
  },
  walk: ['smegenys', 'trachea', 'stemple', 'plauciai', 'sirdis', 'kepenys', 'tulzis', 'skrandis', 'bluznis', 'kasa', 'plonoji', 'storoji', 'inkstai', 'pusle'],
  facts: { smegenys: 3, sirdis: 3, plauciai: 3, skrandis: 3, kepenys: 3, plonoji: 3, storoji: 3, inkstai: 3, pusle: 3, bluznis: 2, kasa: 2, tulzis: 2, trachea: 2, stemple: 2 },
  learn: ['sirdis', 'smegenys', 'skrandis', 'plauciai', 'kepenys', 'storoji', 'plonoji', 'inkstai', 'pusle', 'trachea', 'stemple', 'tulzis', 'bluznis', 'kasa'],
  ask: ['smegenys', 'sirdis', 'plauciai', 'skrandis', 'kepenys', 'plonoji', 'storoji', 'inkstai', 'pusle'],   // have a "who does it" question
  spin: ['smegenys', 'sirdis', 'plauciai', 'kepenys', 'skrandis', 'plonoji', 'storoji', 'inkstai', 'kasa', 'kaukole'],
  mini: ['pusle', 'bluznis', 'tulzis', 'trachea', 'stemple'],
  // layer: where to look; part: what is ill; cures: the first one helps
  cases: [
    { id: 'ranka', tool: '🩻', layer: 'kaulai', part: 'zastikaulis', cures: ['CAST', '🍭', '⚽'] },
    { id: 'pilvas', tool: '🩺', layer: 'organai', part: 'skrandis', cures: ['🫖', '🍭', '🍟'] },
    { id: 'kosulys', tool: '🩺', layer: 'organai', part: 'plauciai', cures: ['🛌', '🍦', '🏃'] },
    { id: 'sirdis', tool: '🩺', layer: 'organai', part: 'sirdis', cures: ['🪑', '🏃', '⚽'] },
    { id: 'galva', tool: '🩻', layer: 'organai', part: 'smegenys', cures: ['😴', '📺', '🍭'] },
    { id: 'kakis', tool: '🩻', layer: 'organai', part: 'storoji', cures: ['🍎', '🍟', '🍫'] },
    { id: 'siusiu', tool: '🩻', layer: 'organai', part: 'pusle', cures: ['🚽', '🥤', '⚽'] },
    { id: 'troskulys', tool: '🩻', layer: 'organai', part: 'inkstai', cures: ['💧', '🧂', '🍫'] },
    { id: 'dantis', tool: '🔦', layer: 'kaulai', part: 'dantys', cures: ['🪥', '🍭', '🍫'] },
    { id: 'kelis', tool: null, layer: 'oda', part: 'kelis', cures: ['🩹', '🍦', '⚽'] }
  ]
};
