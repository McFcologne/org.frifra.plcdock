-- Pandoc filter of the HTML manual (scripts/docs.sh with DOCS_PDF_HTML, e2e/docs/manual-pdf.mjs):
--  * <img src width alt> of MANUAL.md (GitHub shows ![](){width=} as text) becomes a figure with its alt text as caption
--  * <!-- page break --> starts a new page
--  * a block quote becomes a note, or a warning when it speaks of risk
--  * headings get their numbers here (so the table of contents and the running head carry them too)
--  * a chapter with three or more sections gets an opener page: big number, title, its first sentence and its sections
local function esc(s) return (s:gsub('&', '&amp;'):gsub('<', '&lt;'):gsub('>', '&gt;'):gsub('"', '&quot;')) end
local function attr(text, name) return text:match('%s' .. name .. '="([^"]*)"') end

local function figure(inline)
  local src = attr(inline.text, 'src')
  if not src then return nil end
  local alt, width = attr(inline.text, 'alt') or '', attr(inline.text, 'width')
  local class = 'shot'
  if src:match('65%-case') or src:match('/6%d%-image') or src:match('/70%-screen') or src:match('themes') then class = 'shot plain' end
  return pandoc.RawBlock('html', string.format('<figure class="%s"%s><img src="%s" alt="%s"><figcaption>%s</figcaption></figure>',
    class, width and (' style="width:' .. esc(width) .. '"') or '', esc(src), esc(alt), esc(alt)))
end

-- The first sentence of a paragraph and the paragraph without it; nil when it does not end within 260 characters.
-- A full stop ends it when a space follows and the word is no abbreviation.
local abbreviations = { ['e.g.'] = true, ['i.e.'] = true, ['etc.'] = true, ['vs.'] = true, ['approx.'] = true }
local function splitSentence(para)
  local head, length = {}, 0
  for k, inline in ipairs(para.content) do
    length = length + #pandoc.utils.stringify(inline)
    if length > 260 then return nil end
    table.insert(head, inline)
    local nextInline = para.content[k + 1]
    if inline.t == 'Str' and inline.text:match('[%.!?]$') and not abbreviations[inline.text:lower()]
        and nextInline and nextInline.t == 'Space' then
      local tail = {}
      for m = k + 2, #para.content do table.insert(tail, para.content[m]) end
      if #tail == 0 then return nil end
      return pandoc.Para(head), pandoc.Para(tail)
    end
  end
  return nil
end

function Para(para)
  local images, other = {}, false
  for _, inline in ipairs(para.content) do
    if inline.t == 'RawInline' and inline.format == 'html' and inline.text:match('^<img%s') then table.insert(images, inline)
    elseif inline.t ~= 'Space' and inline.t ~= 'SoftBreak' then other = true end
  end
  if #images == 0 or other then return nil end
  local out = {}
  for _, inline in ipairs(images) do local block = figure(inline); if block then table.insert(out, block) end end
  return out
end

function RawBlock(raw)
  if raw.format == 'html' and raw.text:match('^<!%-%-%s*page break%s*%-%->$') then
    return pandoc.RawBlock('html', '<div class="page-break"></div>')
  end
end

function BlockQuote(quote)
  local text = pandoc.utils.stringify(quote)
  local kind = (text:match('[Rr]isk') or text:match('[Ww]arning') or text:match('bricked') or text:match('nothing to do with')) and 'warn' or 'note'
  return pandoc.Div(quote.content, pandoc.Attr('', {'callout', kind}))
end

function Pandoc(doc)
  local blocks, numbers, plain = doc.blocks, {}, {}
  local n1, n2, n3 = 0, 0, 0
  for i, block in ipairs(blocks) do
    if block.t == 'Header' and not block.classes:includes('unnumbered') and block.level <= 3 then
      if block.level == 1 then n1, n2, n3 = n1 + 1, 0, 0; numbers[i] = tostring(n1)
      elseif block.level == 2 then n2, n3 = n2 + 1, 0; numbers[i] = n1 .. '.' .. n2
      else n3 = n3 + 1; numbers[i] = n1 .. '.' .. n2 .. '.' .. n3 end
      plain[i] = pandoc.utils.stringify(block.content)
    end
  end
  local function numbered(i, extra)
    local h = blocks[i]
    local content = pandoc.List({pandoc.Span(numbers[i], pandoc.Attr('', {'hsn'})), pandoc.Space()})
    content:extend(h.content)
    local classes = pandoc.List(h.classes); if extra then classes:insert(extra) end
    return pandoc.Header(h.level, content, pandoc.Attr(h.identifier, classes, h.attributes))
  end
  -- The table of contents is made here: pandoc's own leaves out the headings inside the opener pages.
  local toc, open = {}, false
  for i, block in ipairs(blocks) do
    if block.t == 'Header' and numbers[i] and block.level <= 2 then
      local entry = string.format('<a href="#%s"><span class="hsn">%s</span>%s</a>', block.identifier, numbers[i], esc(plain[i]))
      if block.level == 1 then
        table.insert(toc, (open and '</ul></li>' or '') .. '<li>' .. entry); open = false
      else
        if not open then table.insert(toc, '<ul>'); open = true end
        table.insert(toc, '<li>' .. entry .. '</li>')
      end
    end
  end
  if open then table.insert(toc, '</ul>') end
  table.insert(toc, '</li>')
  doc.meta['toc-html'] = pandoc.MetaBlocks({pandoc.RawBlock('html', '<ul>' .. table.concat(toc) .. '</ul>')})
  local out, i = pandoc.List(), 1
  while i <= #blocks do
    local block = blocks[i]
    if block.t == 'Header' and numbers[i] then
      if block.level == 1 then
        local subs, j = {}, i + 1
        while j <= #blocks and not (blocks[j].t == 'Header' and blocks[j].level == 1) do
          if blocks[j].t == 'Header' and blocks[j].level == 2 and numbers[j] then
            table.insert(subs, string.format('<li><a href="#%s"><span class="n">%s</span>%s</a></li>', blocks[j].identifier, numbers[j], esc(plain[j])))
          end
          j = j + 1
        end
        if #subs >= 3 then
          local parts = pandoc.List({pandoc.RawBlock('html', string.format('<div class="opener-num">%02d</div>', tonumber(numbers[i])))})
          parts:insert(numbered(i, 'opener-title'))
          local lead = blocks[i + 1]
          if lead and lead.t == 'Para' then
            if #pandoc.utils.stringify(lead) <= 260 then
              parts:insert(pandoc.Div({lead}, pandoc.Attr('', {'opener-lead'}))); i = i + 1
            else
              -- a long first paragraph: its first sentence goes on the opener, the rest stays where it is
              local first, rest = splitSentence(lead)
              if first then
                parts:insert(pandoc.Div({first}, pandoc.Attr('', {'opener-lead'})))
                blocks[i + 1] = rest
              end
            end
          end
          parts:insert(pandoc.RawBlock('html', '<ol class="opener-list">' .. table.concat(subs) .. '</ol>'))
          out:insert(pandoc.Div(parts, pandoc.Attr('', {'opener'})))
        else
          out:insert(pandoc.RawBlock('html', '<div class="page-break"></div>'))
          out:insert(numbered(i, 'chapter-head'))
        end
      else
        out:insert(numbered(i))
      end
    else
      out:insert(block)
    end
    i = i + 1
  end
  doc.blocks = out
  return doc
end
