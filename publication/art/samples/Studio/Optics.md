# A pinhole camera

Light passes through a tiny opening. A tall object casts a small, inverted image.

$$
\frac{h}{H}=\frac{d}{D}
$$

## Image height

```python
def image(height, depth, dist):
    return height * depth / dist

print(image(12, 0.1, 30))
```

Try this at the far end of the pier. A **12 m** lighthouse at **30 m** forms an image **4 cm** tall in a **10 cm** box.
