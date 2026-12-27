//! Layer 6 mobile bridge for FigCraft.
//!
//! Exposes FigCraft's L5 [`figcraft_engine::Session`] and L3 [`figcraft_render::render_view`]
//! to Android (Jetpack Compose) via UniFFI, with zero `egui`/`eframe`/`winit` dependencies.

use std::sync::Mutex;

use figcraft_color::Color;
use figcraft_doc::{NodeId, NodeKind};
use figcraft_engine::Session;
use figcraft_geom::Point;
use figcraft_render::{Options as RenderOptions, View as RenderView, render_view};
use serde_json::{Value, json};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum MobileBridgeError {
    #[error("Engine lock poisoned")]
    LockPoisoned,
    #[error("Invalid JSON parameters: {msg}")]
    InvalidJson { msg: String },
    #[error("Command `{cmd}` failed: {msg}")]
    CommandFailed { cmd: String, msg: String },
    #[error("No active document or page")]
    NoActiveDocument,
    #[error("Render failed for viewport {width}x{height}")]
    RenderFailed { width: u32, height: u32 },
    #[error("Sketch stroke too short (need at least 3 points)")]
    StrokeTooShort,
    #[error("Unknown UI block kind: {kind}")]
    UnknownBlock { kind: String },
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct TouchViewport {
    pub width_px: u32,
    pub height_px: u32,
    pub dpr: f32,
    pub pan_x: f64,
    pub pan_y: f64,
    pub zoom: f64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SketchPoint {
    pub x: f64,
    pub y: f64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct RenderFrame {
    pub width: u32,
    pub height: u32,
    /// Premultiplied RGBA8888 pixel buffer from `tiny-skia`, ready for Android `Bitmap.copyPixelsFromBuffer`.
    pub rgba_premul: Vec<u8>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LayerSummary {
    pub id: u64,
    pub name: String,
    pub kind: String,
    pub depth: u32,
    pub visible: bool,
    pub locked: bool,
    pub selected: bool,
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
    pub corner_radius: f64,
    pub opacity: f32,
}

struct EngineState {
    session: Session,
    viewport: TouchViewport,
    dark_mode: bool,
}

impl EngineState {
    fn new(width_px: u32, height_px: u32, dpr: f32, dark_mode: bool) -> Self {
        let mut session = Session::new();
        session.set_ui_dark(dark_mode);

        // Seed a starter 390x844 phone artboard so the mobile canvas opens ready to design.
        let starter_frame = json!({
            "type": "frame",
            "name": "Mobile Screen",
            "x": 0.0,
            "y": 0.0,
            "width": 390.0,
            "height": 844.0,
            "props": {
                "fill": if dark_mode { "#141218" } else { "#FEF7FF" },
                "cornerRadius": 36.0,
                "clip": true
            },
            "children": [
                {
                    "type": "frame",
                    "name": "Top App Bar",
                    "x": 0.0,
                    "y": 0.0,
                    "width": 390.0,
                    "height": 64.0,
                    "props": {
                        "fill": if dark_mode { "#1D1B20" } else { "#F3EDF7" },
                        "layout": "horizontal",
                        "padding": [12.0, 20.0, 12.0, 20.0],
                        "crossAlign": "center",
                        "gap": 12.0
                    },
                    "children": [
                        {
                            "type": "text",
                            "name": "Title",
                            "characters": "FigCraft Mobile",
                            "props": {
                                "fontSize": 20.0,
                                "fontWeight": 600,
                                "fill": if dark_mode { "#E6E0E9" } else { "#1D1B20" }
                            }
                        }
                    ]
                },
                {
                    "type": "frame",
                    "name": "Hero Card",
                    "x": 16.0,
                    "y": 84.0,
                    "width": 358.0,
                    "height": 168.0,
                    "props": {
                        "fill": if dark_mode { "#4F378B" } else { "#EADDFF" },
                        "cornerRadius": 28.0,
                        "layout": "vertical",
                        "padding": 24.0,
                        "gap": 8.0
                    },
                    "children": [
                        {
                            "type": "text",
                            "name": "Card Headline",
                            "characters": "Material 3 Expressive",
                            "props": {
                                "fontSize": 22.0,
                                "fontWeight": 700,
                                "fill": if dark_mode { "#EADDFF" } else { "#21005D" }
                            }
                        },
                        {
                            "type": "text",
                            "name": "Card Subtitle",
                            "characters": "Tap Insert or Sketch to build on tiny-skia",
                            "props": {
                                "fontSize": 14.0,
                                "fill": if dark_mode { "#D0BCFF" } else { "#4F378B" }
                            }
                        }
                    ]
                }
            ]
        });
        let _ = session.execute("node.create", &starter_frame);

        let safe_w = width_px.max(1);
        let safe_h = height_px.max(1);
        let safe_dpr = dpr.max(1.0);
        // Fit the 390x844 frame comfortably inside the initial screen.
        let fit_scale = ((f64::from(safe_w) * 0.84) / 390.0)
            .min((f64::from(safe_h) * 0.72) / 844.0)
            .clamp(0.25, 4.0);
        let pan_x = -((f64::from(safe_w) / fit_scale) - 390.0) * 0.5;
        let pan_y = -((f64::from(safe_h) / fit_scale) - 844.0) * 0.5;

        Self {
            session,
            viewport: TouchViewport {
                width_px: safe_w,
                height_px: safe_h,
                dpr: safe_dpr,
                pan_x,
                pan_y,
                zoom: fit_scale,
            },
            dark_mode,
        }
    }

    fn screen_to_page(&self, screen_x: f64, screen_y: f64) -> Point {
        let z = self.viewport.zoom.max(1e-6);
        Point::new(
            self.viewport.pan_x + screen_x / z,
            self.viewport.pan_y + screen_y / z,
        )
    }

    fn viewport_center_page(&self) -> Point {
        self.screen_to_page(
            f64::from(self.viewport.width_px) * 0.5,
            f64::from(self.viewport.height_px) * 0.5,
        )
    }
}

#[derive(uniffi::Object)]
pub struct MobileFigCraftSession {
    inner: Mutex<EngineState>,
}

#[uniffi::export]
impl MobileFigCraftSession {
    #[uniffi::constructor]
    pub fn new(width_px: u32, height_px: u32, dpr: f32, dark_mode: bool) -> Self {
        Self {
            inner: Mutex::new(EngineState::new(width_px, height_px, dpr, dark_mode)),
        }
    }

    /// Direct passthrough to FigCraft's L5 command engine (`Session::execute`).
    pub fn run_command(
        &self,
        command_id: String,
        params_json: String,
    ) -> Result<String, MobileBridgeError> {
        let params: Value = serde_json::from_str(&params_json)
            .map_err(|e| MobileBridgeError::InvalidJson { msg: e.to_string() })?;
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let result = guard
            .session
            .execute(&command_id, &params)
            .map_err(|e| MobileBridgeError::CommandFailed {
                cmd: command_id,
                msg: e.to_string(),
            })?;
        Ok(result.to_string())
    }

    /// Wirezo-style 1-tap Material 3 Expressive UI block insertion (single undo step via `node.create`).
    pub fn insert_ui_block(
        &self,
        block_kind: String,
        use_viewport_center: bool,
        x: f64,
        y: f64,
    ) -> Result<String, MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let dark = guard.dark_mode;
        let anchor = if use_viewport_center {
            guard.viewport_center_page()
        } else {
            Point::new(x, y)
        };

        let surface = if dark { "#2B2930" } else { "#F3EDF7" };
        let on_surface = if dark { "#E6E0E9" } else { "#1D1B20" };
        let primary = if dark { "#D0BCFF" } else { "#6750A4" };
        let on_primary = if dark { "#381E72" } else { "#FFFFFF" };
        let primary_container = if dark { "#4F378B" } else { "#EADDFF" };
        let on_primary_container = if dark { "#EADDFF" } else { "#21005D" };

        let payload = match block_kind.as_str() {
            "m3_phone_frame" => json!({
                "type": "frame",
                "name": "Phone Screen",
                "x": anchor.x - 195.0,
                "y": anchor.y - 422.0,
                "width": 390.0,
                "height": 844.0,
                "props": {
                    "fill": if dark { "#141218" } else { "#FEF7FF" },
                    "cornerRadius": 36.0,
                    "clip": true
                }
            }),
            "m3_top_bar" => json!({
                "type": "frame",
                "name": "M3 Top App Bar",
                "x": anchor.x - 180.0,
                "y": anchor.y - 32.0,
                "width": 360.0,
                "height": 64.0,
                "props": {
                    "fill": surface,
                    "cornerRadius": 20.0,
                    "layout": "horizontal",
                    "padding": [12.0, 20.0, 12.0, 20.0],
                    "crossAlign": "center",
                    "mainAlign": "spaceBetween"
                },
                "children": [
                    {
                        "type": "text",
                        "name": "Title",
                        "characters": "Screen Title",
                        "props": { "fontSize": 20.0, "fontWeight": 600, "fill": on_surface }
                    },
                    {
                        "type": "ellipse",
                        "name": "Profile Avatar",
                        "width": 32.0,
                        "height": 32.0,
                        "props": { "fill": primary_container }
                    }
                ]
            }),
            "m3_bottom_bar" => json!({
                "type": "frame",
                "name": "M3 Floating Bottom Bar",
                "x": anchor.x - 170.0,
                "y": anchor.y - 36.0,
                "width": 340.0,
                "height": 72.0,
                "props": {
                    "fill": surface,
                    "cornerRadius": 36.0,
                    "layout": "horizontal",
                    "padding": [12.0, 20.0, 12.0, 20.0],
                    "mainAlign": "spaceEvenly",
                    "crossAlign": "center",
                    "effects": [{ "type": "dropShadow", "color": "#00000028", "offset": [0.0, 6.0], "radius": 16.0, "spread": 0.0 }]
                },
                "children": [
                    {
                        "type": "frame",
                        "name": "Active Pill",
                        "width": 64.0,
                        "height": 36.0,
                        "props": { "fill": primary_container, "cornerRadius": 18.0 }
                    },
                    {
                        "type": "ellipse",
                        "name": "Tab 2",
                        "width": 24.0,
                        "height": 24.0,
                        "props": { "fill": on_surface, "opacity": 0.55 }
                    },
                    {
                        "type": "ellipse",
                        "name": "Tab 3",
                        "width": 24.0,
                        "height": 24.0,
                        "props": { "fill": on_surface, "opacity": 0.55 }
                    }
                ]
            }),
            "m3_card" => json!({
                "type": "frame",
                "name": "Expressive Card",
                "x": anchor.x - 164.0,
                "y": anchor.y - 72.0,
                "width": 328.0,
                "height": 144.0,
                "props": {
                    "fill": surface,
                    "cornerRadius": 28.0,
                    "layout": "vertical",
                    "padding": 20.0,
                    "gap": 8.0
                },
                "children": [
                    {
                        "type": "text",
                        "name": "Card Title",
                        "characters": "Expressive Card",
                        "props": { "fontSize": 18.0, "fontWeight": 600, "fill": on_surface }
                    },
                    {
                        "type": "text",
                        "name": "Card Body",
                        "characters": "Auto-layout container with 28dp rounded corners",
                        "props": { "fontSize": 13.0, "fill": on_surface, "opacity": 0.72 }
                    }
                ]
            }),
            "m3_fab" => json!({
                "type": "frame",
                "name": "Squircle FAB",
                "x": anchor.x - 28.0,
                "y": anchor.y - 28.0,
                "width": 56.0,
                "height": 56.0,
                "props": {
                    "fill": primary_container,
                    "cornerRadius": 18.0,
                    "layout": "horizontal",
                    "mainAlign": "center",
                    "crossAlign": "center",
                    "effects": [{ "type": "dropShadow", "color": "#00000030", "offset": [0.0, 4.0], "radius": 12.0, "spread": 0.0 }]
                },
                "children": [
                    {
                        "type": "text",
                        "name": "Plus Icon",
                        "characters": "+",
                        "props": { "fontSize": 24.0, "fontWeight": 600, "fill": on_primary_container }
                    }
                ]
            }),
            "m3_button" => json!({
                "type": "frame",
                "name": "M3 Pill Button",
                "x": anchor.x - 84.0,
                "y": anchor.y - 24.0,
                "width": 168.0,
                "height": 48.0,
                "props": {
                    "fill": primary,
                    "cornerRadius": 24.0,
                    "layout": "horizontal",
                    "mainAlign": "center",
                    "crossAlign": "center",
                    "padding": [10.0, 24.0, 10.0, 24.0]
                },
                "children": [
                    {
                        "type": "text",
                        "name": "Label",
                        "characters": "Continue",
                        "props": { "fontSize": 15.0, "fontWeight": 600, "fill": on_primary }
                    }
                ]
            }),
            "m3_input" => json!({
                "type": "frame",
                "name": "Outlined Text Field",
                "x": anchor.x - 156.0,
                "y": anchor.y - 28.0,
                "width": 312.0,
                "height": 56.0,
                "props": {
                    "fill": "none",
                    "stroke": primary,
                    "strokeWeight": 1.5,
                    "cornerRadius": 14.0,
                    "layout": "horizontal",
                    "padding": [16.0, 16.0, 16.0, 16.0],
                    "crossAlign": "center"
                },
                "children": [
                    {
                        "type": "text",
                        "name": "Placeholder",
                        "characters": "Email or username",
                        "props": { "fontSize": 14.0, "fill": on_surface, "opacity": 0.65 }
                    }
                ]
            }),
            "m3_avatar_row" => json!({
                "type": "frame",
                "name": "List Item Row",
                "x": anchor.x - 164.0,
                "y": anchor.y - 34.0,
                "width": 328.0,
                "height": 68.0,
                "props": {
                    "fill": surface,
                    "cornerRadius": 20.0,
                    "layout": "horizontal",
                    "padding": [12.0, 16.0, 12.0, 16.0],
                    "gap": 14.0,
                    "crossAlign": "center"
                },
                "children": [
                    {
                        "type": "ellipse",
                        "name": "Avatar",
                        "width": 44.0,
                        "height": 44.0,
                        "props": { "fill": primary_container }
                    },
                    {
                        "type": "text",
                        "name": "Row Label",
                        "characters": "List Item Title",
                        "props": { "fontSize": 16.0, "fontWeight": 500, "fill": on_surface }
                    }
                ]
            }),
            other => {
                return Err(MobileBridgeError::UnknownBlock {
                    kind: other.to_string(),
                });
            }
        };

        let result = guard
            .session
            .execute("node.create", &payload)
            .map_err(|e| MobileBridgeError::CommandFailed {
                cmd: "node.create".to_string(),
                msg: e.to_string(),
            })?;
        Ok(result.to_string())
    }

    /// Mockzo-style Sketch-to-UI recognizer: classifies finger stroke points (in screen px)
    /// into real FigCraft nodes (`node.create`).
    pub fn commit_sketch_stroke(
        &self,
        screen_points: Vec<SketchPoint>,
    ) -> Result<String, MobileBridgeError> {
        if screen_points.len() < 3 {
            return Err(MobileBridgeError::StrokeTooShort);
        }

        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;

        let page_pts: Vec<Point> = screen_points
            .iter()
            .map(|p| guard.screen_to_page(p.x, p.y))
            .collect();

        let mut min_x = f64::INFINITY;
        let mut max_x = f64::NEG_INFINITY;
        let mut min_y = f64::INFINITY;
        let mut max_y = f64::NEG_INFINITY;
        let mut path_len = 0.0_f64;

        for (idx, pt) in page_pts.iter().enumerate() {
            min_x = min_x.min(pt.x);
            max_x = max_x.max(pt.x);
            min_y = min_y.min(pt.y);
            max_y = max_y.max(pt.y);
            if idx > 0 {
                let prev = page_pts[idx - 1];
                path_len += ((pt.x - prev.x).powi(2) + (pt.y - prev.y).powi(2)).sqrt();
            }
        }

        let w = (max_x - min_x).max(24.0);
        let h = (max_y - min_y).max(24.0);
        let aspect = w / h;
        let first = page_pts[0];
        let last = page_pts[page_pts.len() - 1];
        let close_dist = ((last.x - first.x).powi(2) + (last.y - first.y).powi(2)).sqrt();
        let diag = (w * w + h * h).sqrt().max(1.0);
        let is_closed = close_dist < diag * 0.35;
        let is_squiggle = !is_closed && aspect > 2.4 && path_len > w * 1.45;

        let dark = guard.dark_mode;
        let primary = if dark { "#D0BCFF" } else { "#6750A4" };
        let on_primary = if dark { "#381E72" } else { "#FFFFFF" };
        let surface = if dark { "#2B2930" } else { "#F3EDF7" };
        let on_surface = if dark { "#E6E0E9" } else { "#1D1B20" };

        let payload = if is_squiggle {
            json!({
                "type": "text",
                "name": "Sketched Text",
                "x": min_x,
                "y": min_y,
                "width": w,
                "characters": "Heading Text",
                "props": {
                    "fontSize": (h * 0.65).clamp(14.0, 32.0),
                    "fontWeight": 600,
                    "fill": on_surface
                }
            })
        } else if aspect > 2.6 && h < 76.0 {
            json!({
                "type": "frame",
                "name": "Sketched Button",
                "x": min_x,
                "y": min_y,
                "width": w,
                "height": h.max(44.0),
                "props": {
                    "fill": primary,
                    "cornerRadius": 999.0,
                    "layout": "horizontal",
                    "mainAlign": "center",
                    "crossAlign": "center"
                },
                "children": [
                    {
                        "type": "text",
                        "name": "Label",
                        "characters": "Action",
                        "props": { "fontSize": 14.0, "fontWeight": 600, "fill": on_primary }
                    }
                ]
            })
        } else if (0.75..=1.35).contains(&aspect) && w < 110.0 {
            json!({
                "type": "ellipse",
                "name": "Sketched Avatar",
                "x": min_x,
                "y": min_y,
                "width": w,
                "height": w,
                "props": { "fill": primary }
            })
        } else if aspect < 0.65 && h > 260.0 {
            json!({
                "type": "frame",
                "name": "Sketched Screen",
                "x": min_x,
                "y": min_y,
                "width": w,
                "height": h,
                "props": {
                    "fill": if dark { "#141218" } else { "#FEF7FF" },
                    "cornerRadius": 32.0,
                    "clip": true
                }
            })
        } else {
            json!({
                "type": "frame",
                "name": "Sketched Card",
                "x": min_x,
                "y": min_y,
                "width": w,
                "height": h,
                "props": {
                    "fill": surface,
                    "cornerRadius": 24.0
                }
            })
        };

        let result = guard
            .session
            .execute("node.create", &payload)
            .map_err(|e| MobileBridgeError::CommandFailed {
                cmd: "node.create".to_string(),
                msg: e.to_string(),
            })?;
        Ok(result.to_string())
    }

    /// Hit-tests the canvas at screen pixel coordinates and updates FigCraft's selection.
    pub fn tap_select(&self, screen_x: f64, screen_y: f64) -> Result<Option<u64>, MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let pt = guard.screen_to_page(screen_x, screen_y);
        let tol = 8.0 / guard.viewport.zoom.max(0.1);
        let page = guard
            .session
            .page()
            .map_err(|_| MobileBridgeError::NoActiveDocument)?;
        let hit = guard
            .session
            .doc()
            .map_err(|_| MobileBridgeError::NoActiveDocument)?
            .hit_test(page, pt, tol, None);

        match hit {
            Some(id) => {
                guard.session.set_selection(vec![id]);
                Ok(Some(id.0))
            }
            None => {
                guard.session.set_selection(Vec::new());
                Ok(None)
            }
        }
    }

    /// Selects a specific layer ID from the Layers bottom sheet.
    pub fn select_layer(&self, node_id: u64) -> Result<(), MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        guard.session.set_selection(vec![NodeId(node_id)]);
        Ok(())
    }

    /// Updates properties on the currently selected layer(s) via `node.set`.
    pub fn update_selected_props(&self, props_json: String) -> Result<String, MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let sel = guard.session.selection();
        if sel.is_empty() {
            return Ok(r#"{"ok":false,"reason":"no_selection"}"#.to_string());
        }
        let mut props: Value = serde_json::from_str(&props_json)
            .map_err(|e| MobileBridgeError::InvalidJson { msg: e.to_string() })?;
        if let Some(obj) = props.as_object_mut() {
            let ids: Vec<Value> = sel.iter().map(|id| json!(id.0)).collect();
            obj.insert("ids".to_string(), Value::Array(ids));
        }
        let result = guard
            .session
            .execute("node.set", &props)
            .map_err(|e| MobileBridgeError::CommandFailed {
                cmd: "node.set".to_string(),
                msg: e.to_string(),
            })?;
        Ok(result.to_string())
    }

    pub fn undo(&self) -> Result<String, MobileBridgeError> {
        self.run_command("edit.undo".to_string(), "{}".to_string())
    }

    pub fn redo(&self) -> Result<String, MobileBridgeError> {
        self.run_command("edit.redo".to_string(), "{}".to_string())
    }

    pub fn delete_selected(&self) -> Result<String, MobileBridgeError> {
        self.run_command("edit.delete".to_string(), "{}".to_string())
    }

    /// Walks the active page's layer tree for the Material 3 Expressive Layers sheet.
    pub fn list_layers(&self) -> Result<Vec<LayerSummary>, MobileBridgeError> {
        let guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let page = guard
            .session
            .page()
            .map_err(|_| MobileBridgeError::NoActiveDocument)?;
        let doc = guard
            .session
            .doc()
            .map_err(|_| MobileBridgeError::NoActiveDocument)?;
        let selected = guard.session.selection();

        let mut out = Vec::new();
        if let Some(page_node) = doc.node(page) {
            for &child_id in page_node.children.iter().rev() {
                collect_layers(doc, child_id, 0, &selected, &mut out);
            }
        }
        Ok(out)
    }

    /// Focal-point-preserving 2-finger pinch-zoom and pan.
    pub fn pan_zoom(
        &self,
        dx_px: f64,
        dy_px: f64,
        scale_delta: f64,
        focal_x_px: f64,
        focal_y_px: f64,
    ) -> Result<TouchViewport, MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let old_zoom = guard.viewport.zoom.max(1e-6);
        let new_zoom = (old_zoom * scale_delta).clamp(0.15, 8.0);

        let page_focal_x = guard.viewport.pan_x + focal_x_px / old_zoom;
        let page_focal_y = guard.viewport.pan_y + focal_y_px / old_zoom;

        guard.viewport.zoom = new_zoom;
        guard.viewport.pan_x = page_focal_x - (focal_x_px + dx_px) / new_zoom;
        guard.viewport.pan_y = page_focal_y - (focal_y_px + dy_px) / new_zoom;

        Ok(guard.viewport.clone())
    }

    pub fn reset_view(&self) -> Result<TouchViewport, MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let w = f64::from(guard.viewport.width_px.max(1));
        let h = f64::from(guard.viewport.height_px.max(1));
        let fit = ((w * 0.84) / 390.0).min((h * 0.72) / 844.0).clamp(0.25, 4.0);
        guard.viewport.zoom = fit;
        guard.viewport.pan_x = -((w / fit) - 390.0) * 0.5;
        guard.viewport.pan_y = -((h / fit) - 844.0) * 0.5;
        Ok(guard.viewport.clone())
    }

    pub fn resize_viewport(
        &self,
        width_px: u32,
        height_px: u32,
        dpr: f32,
    ) -> Result<(), MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        guard.viewport.width_px = width_px.max(1);
        guard.viewport.height_px = height_px.max(1);
        guard.viewport.dpr = dpr.max(1.0);
        Ok(())
    }

    pub fn set_dark_mode(&self, dark_mode: bool) -> Result<(), MobileBridgeError> {
        let mut guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        guard.dark_mode = dark_mode;
        guard.session.set_ui_dark(dark_mode);
        Ok(())
    }

    pub fn get_viewport(&self) -> Result<TouchViewport, MobileBridgeError> {
        let guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        Ok(guard.viewport.clone())
    }

    /// Renders the visible viewport using FigCraft's multi-core `tiny-skia` renderer.
    pub fn render_rgba(&self) -> Result<RenderFrame, MobileBridgeError> {
        let guard = self
            .inner
            .lock()
            .map_err(|_| MobileBridgeError::LockPoisoned)?;
        let page = guard
            .session
            .page()
            .map_err(|_| MobileBridgeError::NoActiveDocument)?;
        let doc = guard
            .session
            .doc()
            .map_err(|_| MobileBridgeError::NoActiveDocument)?;

        let page_bg = doc
            .node(page)
            .and_then(|n| match n.kind {
                NodeKind::Page { background, .. } => Some(background),
                _ => None,
            })
            .unwrap_or(if guard.dark_mode {
                Color::DARK_PAGE
            } else {
                Color::DEFAULT_PAGE
            });

        let view = RenderView {
            origin: (guard.viewport.pan_x, guard.viewport.pan_y),
            scale: guard.viewport.zoom,
            width: guard.viewport.width_px.max(1),
            height: guard.viewport.height_px.max(1),
        };
        let opts = RenderOptions {
            background: Some(page_bg),
            lod: true,
            dark_sections: guard.dark_mode,
            ..RenderOptions::default()
        };

        let pixmap = render_view(doc, page, &view, &opts).ok_or(MobileBridgeError::RenderFailed {
            width: view.width,
            height: view.height,
        })?;

        Ok(RenderFrame {
            width: pixmap.width(),
            height: pixmap.height(),
            rgba_premul: pixmap.data().to_vec(),
        })
    }
}

fn collect_layers(
    doc: &figcraft_doc::Document,
    id: NodeId,
    depth: u32,
    selected: &[NodeId],
    out: &mut Vec<LayerSummary>,
) {
    let Some(node) = doc.node(id) else {
        return;
    };
    let origin = node.transform.translation();
    let kind_label = match &node.kind {
        NodeKind::Frame => "Frame",
        NodeKind::Rectangle => "Rectangle",
        NodeKind::Ellipse { .. } => "Ellipse",
        NodeKind::Text(_) => "Text",
        NodeKind::Group => "Group",
        NodeKind::Vector { .. } => "Vector",
        NodeKind::Section { .. } => "Section",
        NodeKind::Component { .. } => "Component",
        NodeKind::Instance { .. } => "Instance",
        NodeKind::Page { .. } => "Page",
        _ => "Layer",
    };

    out.push(LayerSummary {
        id: node.id.0,
        name: if node.name.is_empty() {
            kind_label.to_string()
        } else {
            node.name.clone()
        },
        kind: kind_label.to_string(),
        depth,
        visible: node.visible,
        locked: node.locked,
        selected: selected.contains(&node.id),
        x: origin.x,
        y: origin.y,
        width: node.width,
        height: node.height,
        corner_radius: node.corners.radii[0],
        opacity: node.opacity,
    });

    for &child_id in node.children.iter().rev() {
        collect_layers(doc, child_id, depth + 1, selected, out);
    }
}
