const { base } = require('./api');

function absoluteUrl(value) {
  if (typeof value !== 'string' || !value.trim()) return '';
  const url = value.trim();
  if (/^https?:\/\//i.test(url)) return url;
  if (url.startsWith('//')) return base.split(':')[0] + ':' + url;
  if (/^[a-z][a-z\d+.-]*:/i.test(url) || /[\u0000-\u001f\\]/.test(url)) return '';
  if (url.startsWith('/')) return base.match(/^https?:\/\/[^/]+/i)[0] + url;
  return base + '/' + url.replace(/^\/+/, '');
}

function highlights(value) {
  let emphasis = false;
  return String(value || '')
    .split(/(<\/?em>)/gi)
    .filter(Boolean)
    .reduce((nodes, part) => {
      if (/^<em>$/i.test(part)) emphasis = true;
      else if (/^<\/em>$/i.test(part)) emphasis = false;
      else
        nodes.push({
          name: 'span',
          attrs: emphasis ? { style: 'color:#214d92;background:#eaf1fb;font-weight:600' } : {},
          children: [{ type: 'text', text: plain(part) }],
        });
      return nodes;
    }, []);
}

function plain(value) {
  return String(value || '')
    .replace(/<[^>]*>/g, '')
    .replace(/&nbsp;/g, ' ')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&amp;/g, '&');
}

// UJCMS sanitises HTML on the server. Adapt URLs and image dimensions for
// rich-text, whose document has no backend origin or website stylesheet.
function richText(html) {
  return String(html || '').replace(/<img\b[^>]*>/gi, (tag) => {
    const match = tag.match(/\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i);
    if (!match) return '';
    const src = absoluteUrl((match[1] || match[2] || match[3] || '').replace(/&amp;/g, '&'));
    if (!src) return '';
    return (
      '<img src="' +
      src.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;') +
      '" style="max-width:100%;height:auto;display:block;margin:16px 0" />'
    );
  });
}

function article(item) {
  return {
    ...item,
    id: String(item.id),
    title: plain(item.title || '无标题'),
    description: plain(item.description || item.highlightBody || item.body || ''),
    titleNodes: item.highlightTitle ? highlights(item.highlightTitle) : [],
    descriptionNodes: item.highlightBody ? highlights(item.highlightBody) : [],
    image: absoluteUrl(item.image),
    date: String(item.publishDate || '').slice(0, 10),
  };
}
function pageData(response, number, size) {
  if (!response || !Array.isArray(response.content)) throw new Error('列表响应无效，请重试。');
  const totalPages = Number(response.page && response.page.totalPages);
  return {
    items: response.content,
    hasMore: response.content.length > 0 && (Number.isFinite(totalPages) ? number < totalPages : response.content.length === size),
    total: Number(response.page && response.page.totalElements) || 0,
  };
}
function appendUnique(current, next) {
  const ids = new Set(current.map((item) => String(item.id)));
  return current.concat(
    next.filter((item) => {
      const id = String(item.id);
      if (ids.has(id)) return false;
      ids.add(id);
      return true;
    }),
  );
}
function facetQuery(groups, selected) {
  const query = {};
  groups.forEach(({ field }) => {
    const value = selected[field.code];
    if (value === undefined || value === '') return;
    query['Q_ArrayEQ_@articleExt-mainsJson$' + field.code + 'Key' + (field.dataType && field.dataType !== 'string' ? '_Int' : '')] = value;
  });
  return query;
}
module.exports = { absoluteUrl, plain, richText, article, pageData, appendUnique, facetQuery };
