"""Package offline visual encoders and precompute the art vs. other prompt bank."""
import hashlib
from pathlib import Path
import argparse
import shutil
import urllib.request

import numpy as np
import onnx
import onnxruntime as ort
from tokenizers import Tokenizer

ASSETS = Path(__file__).resolve().parents[1] / 'app/src/main/assets'
SIG = 'https://huggingface.co/onnx-community/siglip2-base-patch16-224-ONNX/resolve/dedd1e35000301332db9d8d769b3c0f9d5af72ad/'
CCIP = 'https://huggingface.co/deepghs/ccip_onnx/resolve/eb2acdd29af1703388d3d0c04221add322bc9110/ccip-caformer-24-randaug-pruned/'
FILES = {
    'model_feat.onnx': (CCIP+'model_feat.onnx', '4ea118d16496274f4f6e08d3afc768cc592389e8f7f32f8732ce2215c228ac5f'),
    'vision_model_quantized.onnx': (SIG+'onnx/vision_model_quantized.onnx','5f2b401c1a4fc095702a5d45348e17ad46c4f87064085365b43c6e8eaa5c0070'),
    'tokenizer.json': (SIG+'tokenizer.json','cb9140fae3ac5122c972d37adf83e1248471a38147ad76f8215c8872c6fd8322'),
    'text_model_quantized.onnx': (SIG+'onnx/text_model_quantized.onnx','3a0603d3a00c05a80a6ded4743c16aaac7b1e62cdcc7e362e7ce418659b96400')
}

# The text encoder stays on the build machine. Only vectors enter the APK.
ART = ['an anime-style illustration of a character', 'a digital painting or concept art',
       'an illustration of fictional characters', 'a manga drawing or comic strip',
       'a hand-drawn cartoon or sketch', 'fan art of a video game character',
       'an illustrated wallpaper', 'a stylized character portrait']
OTHER = ['a real photograph taken with a camera', 'a phone screenshot of a user interface',
         'a photograph of a pet or animal', 'a photograph of people in real life',
         'a document, receipt or page of text', 'a screenshot of a chat or website',
         'a photo of food or an everyday object', 'a landscape photograph']

def compress_character_model(source, target):
    """Store large weights in int8, use full precision for the actual inference."""
    model = onnx.load(source)
    nodes, scales = [], []
    for tensor in model.graph.initializer:
        if tensor.data_type != onnx.TensorProto.FLOAT or len(tensor.dims) not in (2,4) or np.prod(tensor.dims) <= 2048:
            continue
        name = tensor.name
        raw = onnx.numpy_helper.to_array(tensor)
        axes = 0 if raw.ndim == 2 else (1,2,3)
        scale = np.abs(raw).max(axis=axes).clip(1e-12) / 127
        if raw.ndim == 4:
            scale = scale.reshape(-1,1,1,1)
        tensor.CopyFrom(onnx.numpy_helper.from_array(np.rint(raw/scale).astype('int8'), name=name+'_q'))
        scales.append(onnx.numpy_helper.from_array(scale, name=name+'_scale'))
        nodes.append(onnx.helper.make_node('Cast',[name+'_q'],[name+'_c'],to=onnx.TensorProto.FLOAT))
        nodes.append(onnx.helper.make_node('Mul',[name+'_c',name+'_scale'],[name]))
    existing = list(model.graph.node)
    del model.graph.node[:]
    model.graph.node.extend(nodes + existing)
    model.graph.initializer.extend(scales)
    onnx.checker.check_model(model)
    onnx.save(model,target)


def main(cache):
    cache.mkdir(parents=True, exist_ok=True)
    ASSETS.mkdir(parents=True, exist_ok=True)
    for file, (url, digest) in FILES.items():
        path = cache / file
        if not path.exists():
            urllib.request.urlretrieve(url, path)
        if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise ValueError(f'Invalid checksum: {file}')
    t = Tokenizer.from_file(str(cache / 'tokenizer.json'))
    if not hasattr(t, 'encode'):
        t = t.compile()
    cfg = ort.SessionOptions()
    cfg.intra_op_num_threads = 3
    session = ort.InferenceSession(str(cache / 'text_model_quantized.onnx'), cfg, providers=['CPUExecutionProvider'])
    prompts = []
    for description in ART + OTHER:
        ids = t.encode('this is ' + description + '.').ids
        assert len(ids) == 64
        result, = session.run(['pooler_output'], {'input_ids': np.array([ids], dtype=np.int64)})
        prompts.append(result[0] / np.linalg.norm(result[0]))
    np.asarray(prompts,dtype='>f4').tofile(ASSETS / 'prompts.bin')
    shutil.copyfile(cache / 'vision_model_quantized.onnx', ASSETS / 'siglip.onnx')
    compress_character_model(cache / 'model_feat.onnx', ASSETS / 'ccip.onnx')

if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('cache',type=Path)
    main(parser.parse_args().cache)
