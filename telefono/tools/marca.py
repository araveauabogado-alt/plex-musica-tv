"""Genera el ícono y el logotipo de Surco para teléfono desde el logo 03 (símbolo blanco)."""
import re, sys, cairosvg
src, lockup, out = sys.argv[1], sys.argv[2], sys.argv[3]
sym = open(src).read()
inner = re.search(r'<svg[^>]*>(.*)</svg>', sym, re.S).group(1)
inner = re.sub(r'<c2pa[^>]*>.*?</c2pa[^>]*>', '', inner, flags=re.S)
def wrap(scale, fill='#FFFFFF', bg=None):
    s = 512 * scale; off = (512 - s) / 2
    body = inner.replace('#FFFFFF', fill)
    bgr = f'<rect width="512" height="512" fill="{bg}"/>' if bg else ''
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">{bgr}<g transform="translate({off} {off}) scale({scale})">{body}</g></svg>'
# Primer plano del ícono adaptativo (108 dp, zona segura 66 dp): símbolo al 58 %.
cairosvg.svg2png(bytestring=wrap(0.58).encode(), write_to=f'{out}/drawable-nodpi/ic_launcher_fg.png', output_width=432, output_height=432)
cairosvg.svg2png(bytestring=wrap(0.58).encode(), write_to=f'{out}/drawable-nodpi/ic_launcher_mono.png', output_width=432, output_height=432)
# Ícono de notificación (blanco, transparente) y símbolo para pantallas.
cairosvg.svg2png(bytestring=wrap(0.92).encode(), write_to=f'{out}/drawable-nodpi/ic_notif.png', output_width=96, output_height=96)
cairosvg.svg2png(bytestring=wrap(1.0).encode(), write_to=f'{out}/drawable-nodpi/simbolo.png', output_width=384, output_height=384)
# Logotipo (símbolo + «Surco» en trazos).
cairosvg.svg2png(url=lockup, write_to=f'{out}/drawable-nodpi/logotipo.png', output_height=120)
