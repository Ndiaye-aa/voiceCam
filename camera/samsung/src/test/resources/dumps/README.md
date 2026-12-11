# Dumps da câmera Samsung (golden tests)

`video_idle.txt`, `recording.txt`, `paused.txt` e `photo_mode.txt` são **reais**: dumps do E2 feitos no
Galaxy S25 FE (Android 17 / One UI 9, câmera 17.0.00.76) em 2026-12-11, pela tela de diagnóstico.

`recording_english_no_ids.txt` é **sintético** de propósito: simula a câmera em inglês com ids trocados por uma
atualização, para testar o fallback por texto.

O `photo_mode.txt` real pegou um defeito que o sintético escondia: o id candidato `center_button` existe também
no modo foto, e o botão central real (`center_button_container`) é o mesmo para "Tirar foto" e "Iniciar gravação".

Quando a Samsung atualizar a câmera:

1. No celular, VoiceCam > "Salvar árvore da câmera em 5 s" em cada estado (vídeo parado, gravando, pausado,
   modo foto) — tocar no botão e voltar para a câmera antes de 5 s.
2. Substituir os arquivos daqui pelos novos (mesmos nomes) e olhar o diff: ele mostra o que mudou.
3. Ajustar `SamsungSelectors` até `CameraScreenGoldenTest` passar.
