-- FrameFlow controls, drawn by mpv so they also work above its native video window.
local mp = require 'mp'
local assdraw = require 'mp.assdraw'
local utils = require 'mp.utils'
local overlay = mp.create_osd_overlay('ass-events')
local w, h, scale = 1, 1, 1
local mx, my, inside = 0, 0, false
local last_move, opacity = -100, 0
local dragging, pressed, menu = nil, nil, nil
local highlights, regions = {}, {}
local click_timer = nil
local menu_offset = 0
local external_mouse = nil
local ignore_up_until = 0
local render, seek, volume
local title, favorite, reveal_until = '', false, 0
local compact = ''
local plate, ink, accent = '241B14', 'FFF9F4', 'C7D653'

local function clamp(x, lo, hi) return math.max(lo, math.min(hi, x)) end
local function prop(name, fallback) return mp.get_property_number(name, fallback or 0) end
local function text_escape(text) return tostring(text):gsub('\\', '\\e'):gsub('{', '\\{'):gsub('}', '\\}') end
-- Measure with the same ASS renderer as the visible title, once per title/viewport.
local ruler = mp.create_osd_overlay('ass-events')
ruler.hidden, ruler.compute_bounds = true, true
local title_style = '{\\fnYu Gothic UI\\b700\\fs20\\q2\\bord0\\shad0}'
local fitted = {}
local function fit_title(limit)
    if fitted.name == title and fitted.w == w and fitted.h == h then return fitted.text, fitted.width end
    ruler.res_x, ruler.res_y = w,h
    local chars = {}
    for c in title:gmatch('[%z\1-\127\194-\244][\128-\191]*') do
        chars[#chars+1] = c
        if #chars == 512 then break end
    end
    local function measure(value)
        ruler.data = '{\\an7\\pos(0,0)}'..title_style..text_escape(value)
        local bounds = ruler:update()
        if bounds and bounds.x1 and bounds.x0 then return math.ceil(bounds.x1-bounds.x0)+2 end
        return select(2,value:gsub('[^\128-\191]',''))*16
    end
    local text = table.concat(chars)
    local width = measure(text)
    if width > limit or #text < #title then
        local lo,hi = 0,#chars
        while lo < hi do
            local mid = math.ceil((lo+hi)/2)
            if measure(table.concat(chars,'',1,mid)..'…') <= limit then lo = mid else hi = mid-1 end
        end
        text = table.concat(chars,'',1,lo)..'…'
        width = measure(text)
    end
    fitted = {name=title,w=w,h=h,text=text,width=width}
    return text,width
end
local function clock(seconds)
    seconds = math.floor(math.max(0, seconds))
    if seconds >= 3600 then return string.format('%d:%02d:%02d', math.floor(seconds / 3600), math.floor(seconds / 60) % 60, seconds % 60) end
    return string.format('%d:%02d', math.floor(seconds / 60), seconds % 60)
end
local function add_region(id, x1, y1, x2, y2, action)
    regions[#regions + 1] = {id=id, x1=x1, y1=y1, x2=x2, y2=y2, action=action}
end
local function hit()
    for i=#regions,1,-1 do
        local r = regions[i]
        if mx >= r.x1 and mx <= r.x2 and my >= r.y1 and my <= r.y2 then return r end
    end
end
local function replay_or_pause()
    if mp.get_property_bool('eof-reached', false) then
        mp.commandv('seek', '0', 'absolute', 'exact')
        mp.set_property_bool('pause', false)
    else mp.commandv('cycle', 'pause') end
end
local function toggle_menu(which)
    menu = menu ~= which and which or nil
    menu_offset = 0
end
local function track_rows(kind)
    local rows, seen = {}, {}
    local number_rows = false
    for _,track in ipairs(mp.get_property_native('track-list', {})) do
        if track.type == kind then
            local lang = (track.lang or ''):match('^%s*(.-)%s*$')
            local title = (track.title or ''):match('^%s*(.-)%s*$')
            local label = title ~= '' and title or lang
            if lang ~= '' and title ~= '' and lang:lower() ~= title:lower() then
                label = lang..' · '..title
            end
            if label == '' then label = track.codec or '' end
            if label == '' or seen[label] or (kind == 'sub' and label == 'オフ') then number_rows = true end
            seen[label] = true
            rows[#rows+1] = {id=track.id, title=label}
        end
    end
    if number_rows then
        for i,row in ipairs(rows) do
            row.title = row.title == '' and ('トラック '..i) or (i..' · '..row.title)
        end
    end
    if kind == 'sub' then table.insert(rows, 1, {id='no',title='オフ'}) end
    return rows
end
local function send(name) mp.commandv('script-message', name) end
local suppress_panel_click = false

render = function()
    local rw, rh = mp.get_osd_size()
    if not rw or not rh or rw < 2 or rh < 2 then return end
    scale = clamp(math.min(rw / 480, rh / 270), math.min(0.5, rw / 380, rh / 235), 2)
    w, h = rw / scale, rh / scale
    local mouse = external_mouse or mp.get_property_native('mouse-pos', {})
    mx, my = (mouse.x or 0) / scale, (mouse.y or 0) / scale
    inside = mouse.hover == true
    local visible = mp.get_time() < reveal_until or inside and (dragging ~= nil or menu ~= nil or mp.get_time() - last_move < 1.8)
    local target = visible and 1 or 0
    opacity = opacity + clamp(target - opacity, -0.25, 0.34)
    if opacity < 0.01 then
        overlay:remove()
        regions = {}
        menu = nil
        return
    end
    local a = assdraw.ass_new()
    local function style(color, alpha, x, y, anchor)
        a:new_event()
        a:append(string.format('{\\an%d\\pos(%.2f,%.2f)\\bord0\\shad0\\1c&H%s&\\alpha&H%02X&}',anchor or 7,x or 0,y or 0,color,
            math.floor(255 - (255 - (alpha or 0)) * opacity)))
    end
    local function rect(x1,y1,x2,y2,color,alpha)
        style(color,alpha); a:draw_start(); a:rect_cw(x1,y1,x2,y2); a:draw_stop()
    end
    local function circle(x,y,r,color,alpha)
        style(color,alpha); a:draw_start(); a:round_rect_cw(x-r,y-r,x+r,y+r,r); a:draw_stop()
    end
    local function label(x,y,value,size,color,anchor)
        style(color or 'F4F1ED',0,x,y,anchor or 5)
        a:append(string.format('{\\fnSegoe UI\\fs%d}%s',size,text_escape(value)))
    end
    local function rounded(left,top,right,bottom,color)
        style(color,0); a:draw_start()
        a:round_rect_cw(left,top,right,bottom,math.min(7,(bottom-top)/2,(right-left)/2))
        a:draw_stop()
    end
    -- Paint the icon contours only. The larger hit rectangles stay invisible.
    local function button(id,x,y,r,action)
        local hot = (mx-x)^2 + (my-y)^2 <= r*r
        local color = (hot or menu == id or id == 'favorite' and favorite) and accent or ink
        local function glyph(value,size,font,dy)
            style(color,0,x,y+(dy or 0),5)
            a:append(string.format('{\\fn%s\\fs%d\\b600}%s',font,size,value))
        end
        local function arc(dir,radius,from,to,thickness)
            for i=0,32 do
                local angle = from+(to-from)*i/32
                local px,py = x+dir*radius*math.cos(angle),y+radius*math.sin(angle)
                if i == 0 then a:move_to(px,py) else a:line_to(px,py) end
            end
            for i=32,0,-1 do
                local angle = from+(to-from)*i/32
                a:line_to(x+dir*(radius-thickness)*math.cos(angle),y+(radius-thickness)*math.sin(angle))
            end
        end
        style(color,0)
        a:draw_start()
        if id == 'play' then
            if mp.get_property_bool('pause',false) or mp.get_property_bool('eof-reached',false) then
                a:move_to(x-10,y-16); a:line_to(x+16,y); a:line_to(x-10,y+16)
            else
                a:round_rect_cw(x-11,y-15,x-3,y+15,2)
                a:round_rect_cw(x+3,y-15,x+11,y+15,2)
            end
        elseif id == 'previous' or id == 'next' then
            local dir = id == 'next' and 1 or -1
            a:move_to(x-dir*10,y-11); a:line_to(x+dir*6,y); a:line_to(x-dir*10,y+11)
            a:round_rect_cw(x+dir*9-2,y-11,x+dir*9+2,y+11,1)
        elseif id == 'back' or id == 'forward' then
            local dir = id == 'forward' and 1 or -1
            arc(dir,16,-0.82,4.72,2.8)
            a:move_to(x-dir*2,y-20); a:line_to(x+dir*6,y-14.5); a:line_to(x-dir*2,y-9)
        elseif id == 'more' then
            for i=-1,1 do a:round_rect_cw(x-2,y+7*i-2,x+2,y+7*i+2,2) end
        elseif id == 'compact' then
            a:round_rect_cw(x-12,y-9,x+12,y+9,2)
            a:rect_ccw(x-10,y-7,x+10,y+7)
            if compact == 'true' then a:rect_cw(x-8,y-5,x+1,y+1)
            else a:rect_cw(x-1,y-1,x+8,y+5) end
        elseif id == 'window' then
            a:round_rect_cw(x-12,y-8,x+12,y+8,2)
            a:rect_ccw(x-9.5,y-5.5,x+9.5,y+5.5)
        elseif id == 'fullscreen' then
            for i=-1,1,2 do for j=-1,1,2 do
                a:move_to(x+i*3,y+j*10); a:line_to(x+i*11,y+j*10)
                a:line_to(x+i*11,y+j*2); a:line_to(x+i*8.5,y+j*2)
                a:line_to(x+i*8.5,y+j*7.5); a:line_to(x+i*3,y+j*7.5)
            end end
        elseif id == 'audio' then
            for i,height in ipairs({4,8,11,7,4}) do
                local left = x+(i-3)*4.5-1.3
                a:round_rect_cw(left,y-height,left+2.6,y+height,1.3)
            end
        elseif id == 'mute' then
            a:move_to(x-11,y-4); a:line_to(x-6,y-4); a:line_to(x,y-9)
            a:line_to(x,y+9); a:line_to(x-6,y+4); a:line_to(x-11,y+4)
            if not mp.get_property_bool('mute',false) then
                arc(1,6,-0.8,0.8,2.2); arc(1,11,-0.82,0.82,2.2)
            end
        end
        a:draw_stop()
        if id == 'back' or id == 'forward' then glyph('10',17,'Segoe UI',1)
        elseif id == 'favorite' then glyph(favorite and '★' or '☆',28,'Segoe UI Symbol')
        elseif id == 'sub' then glyph('CC',21,'Segoe UI')
        elseif id == 'mute' and mp.get_property_bool('mute',false) then
            style(color,0,x+7,y,5); a:append('{\\fnSegoe UI\\fs20\\b700}×')
        end
        add_region(id,x-r,y-r,x+r,y+r,action)
    end
    regions = {}
    if title ~= '' then
        local text, width = fit_title(w-136)
        rounded(12,12,38+width,46,plate)
        style(ink,0,25,29,4)
        a:append(title_style..string.format('{\\clip(20,12,%d,46)}%s',w-104,text_escape(text)))

        button('favorite',w-70,29,17,function() send('frameflow-favorite') end)
        button('more',w-31,29,17,function() send('frameflow-menu') end)
    end
    local gap = title ~= '' and math.min(74,(w-148)/4) or math.min(84,w/5)
    if title ~= '' then
        button('previous',w/2-2*gap,h/2,23,function() send('frameflow-previous') end)
        button('next',w/2+2*gap,h/2,23,function() send('frameflow-next') end)
    end
    button('back',w/2-gap,h/2,25,function() mp.commandv('seek','-10','relative','exact') end)
    button('play',w/2,h/2,31,replay_or_pause)
    button('forward',w/2+gap,h/2,25,function() mp.commandv('seek','10','relative','exact') end)

    local duration, position = prop('duration'), prop('time-pos')
    local sy = h-13
    rounded(12,sy-2,w-12,sy+2,'918981')
    if duration > 0 then
        for _,segment in ipairs(highlights) do
            local left = 12 + (w-24)*clamp(segment[1]/duration,0,1)
            local right = 12 + (w-24)*clamp(segment[2]/duration,0,1)
            rect(left,sy-2,math.max(left+2,right),sy+2,'88764B',0)
        end
        local px = 12+(w-24)*clamp(position/duration,0,1)
        rect(12,sy-2,px,sy+2,'C7D653',0)
        local scrubbing = dragging == 'seek' or my > sy-12
        circle(px,sy,scrubbing and 6 or 4,ink,0)
        if scrubbing then
            local preview = clamp((mx-12)/(w-24),0,1)*duration
            if dragging == 'seek' or (mx >= 12 and mx <= w-12) then
                local tx = clamp(mx,48,w-48)
                rounded(tx-34,sy-79,tx+34,sy-52,plate)
                label(tx,sy-66,clock(preview),15)
            end
        end
        add_region('seek',10,h-25,w-10,h,function() end)
    end
    local cy = h-45
    local times = clock(position)..' / '..clock(duration)
    rounded(46,cy-13,math.min(w-170,62+5.8*#times),cy+13,plate)
    button('mute',30,cy,17,function() mp.commandv('cycle','mute') end)
    label(54,cy,times,16,ink,4)
    local volume_visible = (mx >= 9 and mx <= 51 and my >= h-184 and my <= h-27) or dragging == 'volume'
    if volume_visible and not menu then
        rounded(10,h-208,50,h-63,plate)
        rect(28,h-170,32,h-75,'FFFFFF',155)
        local level = mp.get_property_bool('mute',false) and 0 or prop('volume',100)
        local vy = h-75-95*clamp(level/100,0,1)
        rect(28,vy,32,h-75,'C7D653',0); circle(30,vy,6,'FFFFFF',0)
        label(30,h-196,tostring(math.floor(level))..'%',12)
        add_region('volume',9,h-183,51,h-64,function() end)
    end
    local shift = compact ~= '' and 39 or 0
    button('audio',w-144-shift,cy,17,function() toggle_menu('audio') end)
    button('sub',w-105-shift,cy,17,function() toggle_menu('sub') end)
    if shift > 0 then button('compact',w-105,cy,17,function() send('frameflow-compact') end) end
    button('window',w-66,cy,17,function() send('frameflow-window-expand') end)
    button('fullscreen',w-27,cy,17,function() send('frameflow-fullscreen') end)

    if menu then
        local tracks = track_rows(menu)
        local max_rows = math.max(1,math.floor((h-100)/28))
        menu_offset = clamp(menu_offset,0,math.max(0,#tracks-max_rows))
        local count = math.min(#tracks,max_rows)
        local left, bottom = math.max(12,w-258), h-70
        local top = bottom-math.max(1,count)*28-8
        rect(left,top,w-12,bottom,'171717',15)
        local selected = mp.get_property_native(menu == 'audio' and 'aid' or 'sid')
        selected = selected == false and 'no' or tostring(selected)
        if count == 0 then label(left+12,top+18,'トラックなし',13,'FFFFFF',4) end
        for row=1,count do
            local track = tracks[menu_offset+row]
            local y = top+4+(row-1)*28
            if tostring(track.id) == selected then rect(left+4,y,w-16,y+28,'464646',25) end
            label(left+12,y+14,(tostring(track.id)==selected and '✓ ' or '')..track.title,13,'FFFFFF',4)
            local track_id = track.id
            add_region('track',left,y,w-12,y+28,function()
                mp.set_property(menu == 'audio' and 'aid' or 'sid', tostring(track_id)); menu = nil
            end)
        end
    end
    overlay.res_x, overlay.res_y, overlay.z = w,h,1000
    overlay.data = a.text
    overlay:update()
end

seek = function() local d = prop('duration'); if d > 0 then mp.commandv('seek',clamp((mx-12)/(w-24),0,1)*d,'absolute','exact') end end
volume = function()
    mp.set_property_number('volume',clamp((h-75-my)/95*100,0,100))
    mp.set_property_bool('mute',false)
end
mp.observe_property('mouse-pos','native',function(_,value)
    if not value then return end
    local x,y = (value.x or 0)/scale,(value.y or 0)/scale
    if x ~= mx or y ~= my or value.hover ~= inside then last_move = mp.get_time() end
    mx,my,inside = x,y,value.hover == true
    if not inside and not external_mouse then dragging,pressed,menu = nil,nil,nil end
    if dragging == 'seek' then seek() elseif dragging == 'volume' then volume() end
    render()
end)
local function handle_click(event)
    if event.event == 'up' and mp.get_time() < ignore_up_until then return end
    last_move = mp.get_time()
    render()
    local r = hit()
    if event.event == 'down' then
        suppress_panel_click = false
        pressed = r
        if r and (r.id == 'seek' or r.id == 'volume') then
            dragging = r.id
            if dragging == 'seek' then seek() else volume() end
        end
    elseif event.event == 'up' or event.event == 'press' then
        if suppress_panel_click then
            -- Moving the floating panel must not toggle playback on release.
        elseif dragging == 'seek' then seek()
        elseif dragging == 'volume' then volume()
        elseif r and (not pressed or pressed.id == r.id) then r.action()
        elseif not r then
            menu = nil
            if click_timer then click_timer:kill() end
            click_timer = mp.add_timeout(0.3,replay_or_pause)
        end
        dragging,pressed = nil,nil
        suppress_panel_click = false
    end
    render()
end
mp.add_forced_key_binding('MBTN_LEFT','frameflow-click',handle_click,{complex=true})
local function handle_double()
    suppress_panel_click = false
    if click_timer then click_timer:kill() end
    ignore_up_until = mp.get_time()+0.3
    pressed,dragging = nil,nil
    send('frameflow-fullscreen')
end
mp.add_forced_key_binding('MBTN_LEFT_DBL','frameflow-double',handle_double)
local function wheel(amount,volume_only)
    if amount == 0 then return end
    if menu and not volume_only then menu_offset=menu_offset+amount
    elseif title ~= '' and not volume_only then
        send(amount < 0 and 'frameflow-previous' or 'frameflow-next')
    else
        mp.set_property_number('volume',clamp(prop('volume',100)-5*amount,0,100))
        mp.set_property_bool('mute',false)
    end
    last_move=mp.get_time(); render()
end
mp.add_forced_key_binding('WHEEL_UP','frameflow-wheel-up',function() wheel(-1,false) end)
mp.add_forced_key_binding('WHEEL_DOWN','frameflow-wheel-down',function() wheel(1,false) end)
mp.add_forced_key_binding('Shift+WHEEL_UP','frameflow-volume-wheel-up',function() wheel(-1,true) end)
mp.add_forced_key_binding('Shift+WHEEL_DOWN','frameflow-volume-wheel-down',function() wheel(1,true) end)
mp.add_forced_key_binding('f','frameflow-fullscreen-key',function() send('frameflow-fullscreen') end)
mp.add_forced_key_binding('e','frameflow-window-key',function() send('frameflow-window-expand') end)
mp.add_forced_key_binding('ESC','frameflow-escape-key',function()
    if menu then menu=nil else send('frameflow-escape') end
end)
mp.add_forced_key_binding('k','frameflow-pause-key',replay_or_pause)
mp.add_forced_key_binding('SPACE','frameflow-space-key',replay_or_pause)
mp.add_forced_key_binding('RIGHT','frameflow-right-key',function() mp.commandv('seek','5','relative','exact') end)
mp.add_forced_key_binding('LEFT','frameflow-left-key',function() mp.commandv('seek','-5','relative','exact') end)
mp.add_forced_key_binding('UP','frameflow-volume-up',function() mp.set_property_number('volume',clamp(prop('volume',100)+5,0,100)); mp.set_property_bool('mute',false) end)
mp.add_forced_key_binding('DOWN','frameflow-volume-down',function() mp.set_property_number('volume',clamp(prop('volume',100)-5,0,100)); mp.set_property_bool('mute',false) end)
mp.add_forced_key_binding('m','frameflow-mute-key',function() mp.commandv('cycle','mute') end)
mp.register_event('start-file',function()
    if click_timer then click_timer:kill(); click_timer=nil end
    dragging,pressed,menu=nil,nil,nil
    menu_offset,ignore_up_until=0,0
    suppress_panel_click=false
    regions={}
end)
mp.register_script_message('frameflow-header',function(name,star,mode)
    if title ~= name or favorite ~= (star == 'yes') or compact ~= (mode or '') then
        compact = mode or ''
        title, favorite = name:gsub('%c',' '), star == 'yes'
        reveal_until = title ~= '' and mp.get_time()+2 or 0
        render()
    end
end)
mp.register_script_message('frameflow-highlights',function(data) highlights=utils.parse_json(data) or {}; render() end)
mp.register_script_message('frameflow-pointer',function(kind,x,y,width,height,delta)
    local rw,rh = mp.get_osd_size()
    width,height = tonumber(width) or 0,tonumber(height) or 0
    if width <= 0 or height <= 0 or not rw or not rh then return end
    external_mouse = {x=(tonumber(x) or 0)*rw/width,y=(tonumber(y) or 0)*rh/height,hover=kind~='leave'}
    mx,my,inside = external_mouse.x/scale,external_mouse.y/scale,external_mouse.hover
    last_move = mp.get_time()
    if kind == 'leave' then dragging,pressed,menu=nil,nil,nil
    elseif kind == 'move' then
        if dragging == 'seek' then seek() elseif dragging == 'volume' then volume() end
    elseif kind == 'panel-drag' then
        suppress_panel_click = true
        if click_timer then click_timer:kill() end
        pressed = nil
    elseif kind == 'down' or kind == 'up' then handle_click({event=kind})
    elseif kind == 'double' then handle_double()
    elseif kind == 'wheel' or kind == 'volume-wheel' then
        return wheel(tonumber(delta) or 0,kind == 'volume-wheel')
    end
    render()
end)
mp.add_periodic_timer(0.05,function()
    local ok,err=pcall(render)
    mp.set_property_native('user-data/frameflow-controls',{visible=opacity>0.01,hover=inside,opacity=opacity,
        pointer=external_mouse,regions=#regions,error=not ok and tostring(err) or nil})
end)
send('frameflow-controls-ready')
