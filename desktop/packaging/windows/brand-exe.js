// Gives jpackage's generic launcher the app's icon and version details.
// Usage: node brand-exe.js <launcher.exe> <output.exe> <icon.ico> <version>
const fs = require('fs');

(async () => {
  const PE = await import(require.resolve('pe-library')).then((m) => m.default ?? m);
  const ResEdit = await import(require.resolve('resedit')).then((m) => m.default ?? m);
  const [input, output, icon, version] = process.argv.slice(2);
  const lang = 1033;
  const codepage = 1200;

  const exe = PE.NtExecutable.from(fs.readFileSync(input), { ignoreCert: true });
  const res = PE.NtExecutableResource.from(exe);

  const icons = ResEdit.Data.IconFile.from(fs.readFileSync(icon)).icons.map((i) => i.data);
  const groups = ResEdit.Resource.IconGroupEntry.fromEntries(res.entries);
  const targets = groups.length ? groups.map((g) => [g.id, g.lang]) : [[1, lang]];
  for (const [id, l] of targets) ResEdit.Resource.IconGroupEntry.replaceIconsForResource(res.entries, id, l, icons);

  res.entries = res.entries.filter((e) => e.type !== 16); // drop the launcher's own version block
  const info = ResEdit.Resource.VersionInfo.createEmpty();
  info.lang = lang;
  const [major, minor, patch] = version.split('.').map(Number);
  info.setFileVersion(major, minor, patch, 0, lang);
  info.setProductVersion(major, minor, patch, 0, lang);
  info.setStringValues({ lang, codepage }, {
    ProductName: 'Sinatura',
    FileDescription: 'Sinatura',
    CompanyName: 'Aiazo',
    InternalName: 'Sinatura',
    OriginalFilename: 'Sinatura.exe',
  });
  info.outputToResourceEntries(res.entries);

  res.outputResource(exe);
  fs.writeFileSync(output, Buffer.from(exe.generate()));
})().catch((e) => { console.error(e); process.exit(1); });
