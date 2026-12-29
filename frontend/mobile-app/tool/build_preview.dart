import 'dart:convert';
import 'dart:io';

/// Собирает один файл preview.html из готового build/web. Он открывается двойным щелчком, без интернета и сервера.
///
/// flutter build web --release --no-web-resources-cdn
/// dart run tool/build_preview.dart [куда положить]
void main(List<String> args) {
  const web = 'build/web';
  String pack(List<int> bytes) => base64Encode(gzip.encode(bytes));
  List<int> read(String path) => File('$web/$path').readAsBytesSync();

  // Переменные начертания иконок приложение не использует. Движок настоящей карты из файла не запускается, вместо него схема улиц.
  bool unused(String name) => name.contains('LucideVariable') || name.contains('packages/mapigrade/');
  final fonts = (jsonDecode(utf8.decode(read('assets/FontManifest.json'))) as List).where((f) => !unused('$f')).toList();

  final files = <String, String>{};
  for (final f in Directory('$web/assets').listSync(recursive: true).whereType<File>()) {
    final path = f.path.substring(web.length + 1);
    if (unused(path) || path.endsWith('NOTICES')) continue;
    files[path] = pack(path.endsWith('FontManifest.json') ? utf8.encode(jsonEncode(fonts)) : f.readAsBytesSync());
  }

  final out = File(args.isEmpty ? 'build/preview.html' : args.first)..parent.createSync(recursive: true);
  out.writeAsStringSync('''
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Tulpar preview</title>
<style>
  html, body { margin: 0; height: 100%; background: #05070b; }
  body { display: flex; align-items: center; justify-content: center; }
  #app { position: relative; overflow: hidden; width: 100vw; height: 100dvh; background: #0B0F17; }
  @media (min-width: 600px) { #app { width: 390px; height: min(844px, 100dvh); border-radius: 28px; box-shadow: 0 0 0 1px #263348; } }
</style>
</head>
<body>
<div id="app"></div>
<script>
const FILES = ${jsonEncode(files)};
const KIT = "${pack(read('canvaskit/canvaskit.js'))}", WASM = "${pack(read('canvaskit/canvaskit.wasm'))}", MAIN = "${pack(read('main.dart.js'))}";
async function unpack(b64) {
  const raw = Uint8Array.from(atob(b64), c => c.charCodeAt(0));
  return new Uint8Array(await new Response(new Blob([raw]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer());
}
const script = bytes => URL.createObjectURL(new Blob([bytes], { type: 'text/javascript' }));
const realFetch = window.fetch.bind(window);
window.fetch = async (input, init) => {
  const url = decodeURIComponent(String(input && input.url || input).split('?')[0]);
  const key = Object.keys(FILES).find(k => url.endsWith(k));
  return key ? new Response(await unpack(FILES[key]), { status: 200 }) : realFetch(input, init);
};
(async () => {
  const kit = await import(script(await unpack(KIT)));
  const wasm = await unpack(WASM);
  window.flutterCanvasKit = await kit.default({
    instantiateWasm: (imports, done) => { WebAssembly.instantiate(wasm, imports).then(r => done(r.instance, r.module)); return {}; },
  });
  window.flutterCanvasKitLoaded = Promise.resolve(window.flutterCanvasKit);
  window._flutter = { loader: { didCreateEngineInitializer: async init =>
    (await init.initializeEngine({ hostElement: document.getElementById('app'), renderer: 'canvaskit' })).runApp() } };
  const s = document.createElement('script');
  s.src = script(await unpack(MAIN));
  document.body.append(s);
})();
</script>
</body>
</html>
''');
  stdout.writeln('${out.path}: ${(out.lengthSync() / 1024 / 1024).toStringAsFixed(1)} МБ');
}
