# Dumps da câmera Samsung (golden tests)

Os arquivos `*.txt` aqui são **sintéticos**: foram montados a partir dos seletores candidatos,
antes do experimento E2. Depois do E2:

1. No S25, abra o VoiceCam > Diagnóstico > "Salvar árvore da câmera" em cada estado
   (vídeo parado, gravando, pausado, modo foto).
2. Substitua os arquivos daqui pelos dumps reais (mesmos nomes).
3. Ajuste `SamsungSelectors` até `CameraScreenGoldenTest` passar.

Quando a Samsung atualizar a câmera, repita: o diff dos dumps mostra o que mudou.
