export type Point = { x: number; y: number }
export type Camera = Point & { scale: number }

export const fullMap: Camera = { x: 0, y: 0, scale: 1 }

export function clamp(value: number, min: number, max: number) {
  return Math.min(max, Math.max(min, value))
}

export function moveMap(camera: Camera, from: Point, to: Point, scale: number): Camera {
  const nextScale = clamp(scale, 1, 5)
  const ratio = nextScale / camera.scale
  return {
    scale: nextScale,
    x: clamp(to.x - (from.x - camera.x) * ratio, 1 - nextScale, 0),
    y: clamp(to.y - (from.y - camera.y) * ratio, 1 - nextScale, 0),
  }
}

export function project(camera: Camera, point: Point): Point {
  return { x: camera.x + point.x * camera.scale, y: camera.y + point.y * camera.scale }
}

export function nearestPoint<T extends Point>(points: readonly T[], camera: Camera, target: Point, width: number, height: number) {
  let nearest: T | undefined
  let best = 13 ** 2
  for (const point of points) {
    const center = project(camera, point)
    const distance = ((center.x - target.x) * width) ** 2 + ((center.y - target.y) * height) ** 2
    if (distance < best) {
      best = distance
      nearest = point
    }
  }
  return nearest
}
