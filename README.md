# OCR-extrator

Aplicativo Android que extrai o texto de uma imagem e o copia para a área de transferência.

Uso: no gerenciador de arquivos, toque na imagem → "Abrir com" → "OCR-extrator". Arraste o dedo sobre a imagem para marcar a zona
do texto (sem zona marcada, a imagem inteira é lida), escolha o idioma e toque em "Extrair texto". Depois toque em "Copiar"
(copia e fecha o aplicativo) ou "Fechar".

O reconhecimento é feito no aparelho (ML Kit), sem internet.

Para gerar o APK: envie estes arquivos para um repositório do GitHub, vá em Actions → "Gerar APK" → Run workflow e baixe
"OCR-extrator-apk" em Artifacts.
