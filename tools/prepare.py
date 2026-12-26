"""Package offline visual encoders."""
import hashlib
from pathlib import Path
import argparse
import urllib.request

import numpy as np
import onnx

ASSETS = Path(__file__).resolve().parents[1] / 'app/src/main/assets'
WD = 'https://huggingface.co/SmilingWolf/wd-vit-tagger-v3/resolve/7f6b584d0bd3f55c4531f14ba3d4761b2bccdc0f/'
CCIP = 'https://huggingface.co/deepghs/ccip_onnx/resolve/eb2acdd29af1703388d3d0c04221add322bc9110/ccip-caformer-24-randaug-pruned/'
FILES = {
    'model_feat.onnx': (CCIP+'model_feat.onnx', '4ea118d16496274f4f6e08d3afc768cc592389e8f7f32f8732ce2215c228ac5f'),
    'wd_vit_v3.onnx': (WD+'model.onnx', '35f23693620b668f4d53fd3c62bf65e40af739bc52c7eb0fbc49258b58d065b6'),
}

def picture_model(source, target):
    """Drop the tag layer and take the same planar RGB input as the app's other model."""
    model = onnx.load(source)
    graph = model.graph
    conv = next(n for n in graph.node if n.op_type == 'Conv')
    before = {n.output[0] for n in graph.node[:3]}
    assert [n.op_type for n in graph.node[:3]] == ['Transpose', 'Div', 'Sub'] and conv.input[0] in before
    end = next(i for i, n in enumerate(graph.node) if n.op_type == 'ReduceMean')
    nodes = list(graph.node)[3:end+1]
    # Nodes are copied when they are added again, so change them first.
    conv.input[0], nodes[-1].output[0] = 'pixels', 'vector'
    del graph.node[:], graph.input[:], graph.output[:], graph.value_info[:]
    graph.node.extend(nodes)
    graph.input.append(onnx.helper.make_tensor_value_info('pixels', onnx.TensorProto.FLOAT, [1, 3, 448, 448]))
    graph.output.append(onnx.helper.make_tensor_value_info('vector', onnx.TensorProto.FLOAT, [1, 768]))
    used = {i for n in nodes for i in n.input}
    keep = [i for i in graph.initializer if i.name in used]
    del graph.initializer[:]
    graph.initializer.extend(keep)
    # Trained on BGR.
    kernel = next(i for i in graph.initializer if i.name == conv.input[1])
    kernel.CopyFrom(onnx.numpy_helper.from_array(onnx.numpy_helper.to_array(kernel)[:, ::-1].copy(), name=kernel.name))
    opset = next(o.version for o in model.opset_import if o.domain == '')
    del model.opset_import[:]
    model.opset_import.append(onnx.helper.make_opsetid('', opset))
    onnx.save(model, target)

def compress(source, target):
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


def fixed(source, target):
    """One picture, constant shapes, x*x for squares and whole layer norms: what the NPU driver can take."""
    import onnxruntime as ort
    model = onnx.load(source)
    for value in list(model.graph.input) + list(model.graph.output):
        value.type.tensor_type.shape.dim[0].ClearField('dim_param')
        value.type.tensor_type.shape.dim[0].dim_value = 1
    # LayerNormalization is part of the standard set from 17. Nothing used here changed since 14.
    opset = next(o for o in model.opset_import if o.domain == '')
    opset.version = max(opset.version, 17)
    del model.graph.value_info[:]
    options = ort.SessionOptions()
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    options.optimized_model_filepath = str(target)
    ort.InferenceSession(model.SerializeToString(), options, providers=['CPUExecutionProvider'])
    model = onnx.load(target)
    graph = model.graph
    init = {i.name: onnx.numpy_helper.to_array(i) for i in graph.initializer}
    uses = {}
    for n in graph.node:
        for i in n.input:
            uses.setdefault(i, []).append(n)
    def after(name, kind):
        found = uses.get(name, [])
        return found[0] if len(found) == 1 and found[0].op_type == kind else None
    def constant(n, data):
        rest = [i for i in n.input if i != data]
        return init.get(rest[0]) if len(rest) == 1 else None
    drop, put = set(), {}
    for mean in graph.node:
        if mean.op_type != 'ReduceMean':
            continue
        x = mean.input[0]
        sub = after(mean.output[0], 'Sub')
        if sub is None or list(sub.input) != [x, mean.output[0]]:
            continue
        power = next((n for n in uses[sub.output[0]] if n.op_type == 'Pow'), None)
        div = next((n for n in uses[sub.output[0]] if n.op_type == 'Div'), None)
        if power is None or div is None or init[power.input[1]] != 2:
            continue
        spread = after(power.output[0], 'ReduceMean')
        add = after(spread.output[0], 'Add')
        root = after(add.output[0], 'Sqrt')
        scale = after(div.output[0], 'Mul')
        weight = None if scale is None else constant(scale, div.output[0])
        axes = [list(next(a for a in n.attribute if a.name == 'axes').ints) for n in (mean, spread)]
        if root is None or div.input[1] != root.output[0] or axes != [[-1], [-1]] or weight is None or weight.ndim != 1:
            continue
        bias = after(scale.output[0], 'Add')
        offset = None if bias is None else constant(bias, scale.output[0])
        last = bias if offset is not None and offset.shape == weight.shape else scale
        names = [next(i for i in scale.input if i != div.output[0])]
        if last is bias:
            names.append(next(i for i in bias.input if i != scale.output[0]))
        put[last.output[0]] = onnx.helper.make_node('LayerNormalization', [x, *names], [last.output[0]], name=mean.name + '_norm',
                                                    axis=-1, epsilon=float(constant(add, spread.output[0])))
        drop.update(n.output[0] for n in (mean, sub, power, spread, add, root, div, scale, last))
    nodes = []
    for n in graph.node:
        if n.output[0] in put:
            nodes.append(put[n.output[0]])
        elif n.output[0] not in drop:
            if n.op_type == 'Pow' and n.input[1] in init and init[n.input[1]].size == 1 and init[n.input[1]] == 2:
                n = onnx.helper.make_node('Mul', [n.input[0], n.input[0]], [n.output[0]], name=n.name)
            nodes.append(onnx.NodeProto.FromString(n.SerializeToString()))
    del graph.node[:], graph.value_info[:]
    graph.node.extend(nodes)
    used = {i for n in nodes for i in n.input}
    keep = [onnx.TensorProto.FromString(i.SerializeToString()) for i in graph.initializer if i.name in used]
    del graph.initializer[:]
    graph.initializer.extend(keep)
    del model.opset_import[:]
    model.opset_import.append(onnx.helper.make_opsetid('', 17))
    onnx.checker.check_model(model)
    onnx.save(model, target)

def convolutional(source, target, side=448):
    """
    The same picture model with its layers as 1x1 convolutions, for the NPU and the CPU. On a recent Snapdragon phone
    this took 37 ms instead of 128 ms. The outputs are equal.
    """
    helper, tensors = onnx.helper, onnx.numpy_helper
    graph = onnx.load(source).graph
    weights = {i.name: tensors.to_array(i) for i in graph.initializer}
    # The exporter gave the layer weights numbers. In order: qkv, proj, fc1 and fc2 of every block.
    layers = [i for n in graph.node if n.op_type == 'MatMul' for i in n.input if i in weights]
    assert len(layers) == 48 and graph.node[-1].op_type == 'ReduceMean'
    nodes, constants = [], {}
    n, model = side // 16, 'core_model.'
    def keep(name, array):
        constants[name] = np.ascontiguousarray(array)
        return name
    def add(kind, inputs, output=None, **attributes):
        output = output or f'{kind}_{len(nodes)}'
        nodes.append(helper.make_node(kind, inputs, [output], name=f'node_{output}', **attributes))
        return output
    def shape(*size):
        return keep('shape_' + '_'.join(map(str, size)), np.array(size, np.int64))
    def number(value):
        return keep(f'number_{value}', np.array(value, np.float32))
    def grid(x):
        return add('Transpose', [add('Reshape', [x, shape(1, n, n, 768)])], perm=[0, 3, 1, 2])
    def line(x):
        return add('Reshape', [add('Transpose', [x], perm=[0, 2, 3, 1]), shape(1, n*n, 768)])
    def layer(x, name, weight, bias):
        return add('Conv', [x, keep(name + '.w', weight.T[:, :, None, None]), keep(name + '.b', bias)], kernel_shape=[1, 1])
    def norm(x, name):
        return add('LayerNormalization', [x, keep(name + '.w', weights[name + '.weight']), keep(name + '.b', weights[name + '.bias'])],
                   axis=-1, epsilon=1e-6)
    x = add('Conv', ['pixels', keep('patch.w', weights[model + 'patch_embed.proj.weight']), keep('patch.b', weights[model + 'patch_embed.proj.bias'])],
            kernel_shape=[16, 16], strides=[16, 16])
    x = add('Add', [line(x), keep('position', weights[model + 'pos_embed'])])
    for b in range(12):
        name = f'{model}blocks.{b}.'
        qkv, proj, fc1, fc2 = (weights[i] for i in layers[4*b:4*b+4])
        y, bias = grid(norm(x, name + 'norm1')), weights[name + 'attn.qkv.bias']
        q, k, v = (add('Reshape', [line(layer(y, name + part, qkv[:, 768*j:768*(j+1)], bias[768*j:768*(j+1)])), shape(1, n*n, 12, 64)])
                   for j, part in enumerate('qkv'))
        q, v = (add('Transpose', [i], perm=[0, 2, 1, 3]) for i in (q, v))
        k = add('Transpose', [k], perm=[0, 2, 3, 1])
        y = add('Softmax', [add('MatMul', [add('Mul', [q, number(.125)]), k])], axis=-1)
        y = add('Transpose', [add('MatMul', [y, v])], perm=[0, 2, 1, 3])
        y = layer(grid(add('Reshape', [y, shape(1, n*n, 768)])), name + 'proj', proj, weights[name + 'attn.proj.bias'])
        x = add('Add', [x, line(y)])
        y = layer(grid(norm(x, name + 'norm2')), name + 'fc1', fc1, weights[name + 'mlp.fc1.bias'])
        # GELU, tanh form: y/2 * (1 + tanh(sqrt(2/pi) * (y + 0.044715 y^3)))
        t = add('Mul', [add('Mul', [y, add('Mul', [y, y])]), number(.044715)])
        t = add('Tanh', [add('Mul', [add('Add', [y, t]), number(.7978846)])])
        y = add('Mul', [add('Mul', [y, add('Add', [t, number(1.)])]), number(.5)])
        x = add('Add', [x, line(layer(y, name + 'fc2', fc2, weights[name + 'mlp.fc2.bias']))])
    add('ReduceMean', [norm(x, model + 'norm')], 'vector', axes=[1], keepdims=0)
    info = lambda name, size: helper.make_tensor_value_info(name, onnx.TensorProto.FLOAT, size)
    made = helper.make_model(helper.make_graph(nodes, 'wd', [info('pixels', [1, 3, side, side])], [info('vector', [1, 768])],
                                               [tensors.from_array(a, name=i) for i, a in constants.items()]),
                             opset_imports=[helper.make_opsetid('', 17)], ir_version=8)
    onnx.checker.check_model(made)
    onnx.save(made, target)

def main(cache):
    cache.mkdir(parents=True, exist_ok=True)
    ASSETS.mkdir(parents=True, exist_ok=True)
    for file, (url, digest) in FILES.items():
        path = cache / file
        if not path.exists():
            urllib.request.urlretrieve(url, path)
        if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise ValueError(f'Invalid checksum: {file}')
    picture_model(cache / 'wd_vit_v3.onnx', cache / 'wd_vector.onnx')
    convolutional(cache / 'wd_vector.onnx', cache / 'fixed_wd.onnx')
    fixed(cache / 'model_feat.onnx', cache / 'fixed_ccip.onnx')
    for name in ('wd.onnx', 'ccip.onnx'):
        compress(cache / ('fixed_' + name), ASSETS / name)

if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('cache',type=Path)
    main(parser.parse_args().cache)
