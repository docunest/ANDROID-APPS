import collections,glob,os
files={os.path.basename(p)[:-4]:p for p in glob.glob('isa/**/*.obj',recursive=True)}
files.update({os.path.basename(p)[:-4]:p for p in glob.glob('po/**/*.obj',recursive=True)})
C=collections.defaultdict(set)
for f in('isa_element_parts.txt','partof_element_parts.txt'):
  for l in open(f).read().split('\n')[1:]:
    a=l.split('\t')
    if len(a)>2:C[a[1].strip().lower()].add(a[2].strip())
