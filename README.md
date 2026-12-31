# CastPro

Sua TV ou projetor Android no **Espelhar Tela** do iPhone, iPad e Mac. Grátis, sem anúncios e sem assinatura.

![Tela inicial](docs/castpro-inicio.png)

**[Instalar passo a passo](https://alfredosilva87-dotcom.github.io/castpro/)**: a mesma página serve para iPhone, Android, Mac e Windows.

## Baixar

| Para | Arquivo |
|---|---|
| **TV, projetor ou Fire TV** (Android 6 ou mais novo) | [CastPro.apk](../../releases/latest/download/CastPro.apk) |
| **Mac**, opcional, para os vídeos e a legenda (Apple Silicon, macOS 26 ou mais novo) | [CastPro-Mac.zip](../../releases/latest/download/CastPro-Mac.zip) |

O espelhamento funciona só com o app da TV. O do Mac serve para ver na TV os vídeos de uma pasta e para a legenda automática.

## Instalar no projetor ou na TV

**Pelo pendrive**
1. Copie o `CastPro.apk` para um pendrive e ligue-o no projetor.
2. Abra o gerenciador de arquivos do projetor e clique no `CastPro.apk`.
3. Se ele avisar sobre fontes desconhecidas, abra as configurações que ele mostrar, permita e volte.
4. Clique em **Instalar** e abra o CastPro.

**Pela internet**
1. Na loja de apps do aparelho, instale o **Downloader** (by AFTVnews).
2. Abra-o, digite **2016697** e espere alguns segundos: o CastPro começa a baixar.
3. Clique em **Instalar**.

**Para atualizar depois:** no CastPro, abra **Sobre** e clique em **Atualizar**.

**Depois de instalar**, para a tela abrir sozinha quando o iPhone conectar: no CastPro, vá em **Configurações > Abrir ao conectar** e libere a permissão que ele pedir. Alguns projetores não têm essa opção; neles, abra o CastPro antes de espelhar.

Não funciona em aparelhos sem Android, como os Fire TV com Vega OS e projetores com sistema próprio (Linux, VIDAA, webOS, Tizen).

## Usar

1. Deixe o iPhone e a TV no mesmo Wi-Fi e abra o CastPro na TV.
2. No iPhone, abra a **Central de Controle** e toque em **Espelhar Tela**.
3. Escolha o nome da TV.

Netflix, Disney+ e outros apps protegidos ficam com a tela preta no espelhamento. É uma trava deles.

## Celular como controle

Na TV, abra **Celular** e aponte a câmera do telefone para o código. Abre uma página no navegador, sem instalar nada, com setas, OK, volume, teclado e as capas dos seus vídeos. Funciona só no Wi-Fi da casa, e cada aparelho pode ser removido na mesma tela.

## Instalar no Mac

1. Abra o `CastPro-Mac.zip` e arraste o **CastPro Legendas** para Aplicativos.
2. O app não é assinado pela Apple, então na primeira vez o Mac bloqueia. Vá em **Ajustes do Sistema > Privacidade e Segurança** e clique em **Abrir Mesmo Assim**.
3. Na TV, abra **Vídeos** e digite o código de 6 números que aparece na janela do Mac.

Versões novas aparecem na própria janela do app, com o botão **Atualizar** (a partir da 1.9.1).

Para capas de arquivos MKV, instale também o `ffmpeg` (`brew install ffmpeg`).

## Privacidade

Nada passa por servidores nossos. O app só consulta duas coisas fora da sua rede, e dá para desligar as duas: o nome das séries, no [TVmaze](https://www.tvmaze.com) (CC BY-SA), para trazer as sinopses, e esta página, para saber se há versão nova.

## English

Free AirPlay receiver for Android TVs, projectors and Fire TV. Install `CastPro.apk` from the latest release, open it, and pick the TV under Screen Mirroring on your iPhone. The app speaks Portuguese and English.

## Código e licença

[GPL-3.0](LICENSE). Feito em cima de [android-airplay-server](https://github.com/jqssun/android-airplay-server), de jqssun, e do [UxPlay](https://github.com/FDH2/UxPlay). O README original está em [docs/README-base.md](docs/README-base.md).

Compilar: `git clone --recurse-submodules`, depois `./empacotar.sh`. Para assinar com a sua chave, veja o README original.
