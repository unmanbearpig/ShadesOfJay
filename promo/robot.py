import ctypes as C, espeakng_loader as loader, os, wave

lib = C.CDLL(loader.get_library_path())
rate = lib.espeak_Initialize(
    2, 0, os.fsencode(os.path.dirname(loader.get_data_path())), 0
)
print(rate, lib.espeak_SetVoiceByName(b"ru"))
chunks = []


@C.CFUNCTYPE(C.c_int, C.c_void_p, C.c_int, C.c_void_p)
def receive(data, n, events):
    if data:
        chunks.append(C.string_at(data, n * 2))
    return 0


lib.espeak_SetSynthCallback(receive)
for k, v in [(1, 130), (3, 33), (4, 8)]:
    lib.espeak_SetParameter(k, v, 0)


def speak(s, path, *, phonemes=False):
    chunks.clear()
    b = s.encode()
    flags = 1 | (0x100 if phonemes else 0)  # UTF-8 and optional eSpeak phoneme input
    if lib.espeak_Synth(b, len(b) + 1, 0, 1, 0, flags, None, None):
        raise RuntimeError("Speech synthesis failed")
    lib.espeak_Synchronize()
    with wave.open(path, "wb") as f:
        f.setparams((1, 2, rate, 0, "NONE", ""))
        f.writeframes(b"".join(chunks))


lines = [
    "Шэйдз ов Джэй. Фо́р А́ндройд.",
    "Сэлэ́кт зэ ви́део куо́лити. Старт зэ даунло́уд.",
    "Тэп зэ ви́део. Плэй уайл ит даунло́удз.",
    "Вайт сэ́кшэнз ар о́лрэди сэйвд он ёр дива́йс.",
    "Сик эхэ́д. Зэ плэ́йэр фэ́чиз зэт сэ́кшэн фёрст.",
    "О́пэн чэ́птэрз. Сэлэ́кт э та́ймстэмп ту джамп дирэ́ктли ту зэт по́йнт.",
    "Ванс зэ даунло́уд из компли́т, плэ́йбэк вёркс офла́йн.",
    "Шэйдз ов Джэй. Фо́р А́ндройд.",
    "Энэ́йбл о́томатик даунло́удз он вай фай.",
    "Зэ ви́део из сэйвд эз ю вотч.",
    "Сэлэ́кт дилит плэйд. Чэк зэ файл сайз.",
    "Конфёрм. Зи а́зэр ви́деоз римэйн.",
]
if __name__ == "__main__":
    for i, s in enumerate(lines):
        speak(s, f"v{i}.wav")
